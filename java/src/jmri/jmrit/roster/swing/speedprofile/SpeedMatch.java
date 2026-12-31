package jmri.jmrit.roster.swing.speedprofile;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.StringJoiner;
import java.util.TreeMap;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.swing.Timer;

import jmri.InstanceManager;
import jmri.PowerManager;
import jmri.ProgListener;
import jmri.Programmer;
import jmri.ProgrammerException;
import jmri.jmrix.bachrus.speedmatcher.StartingMomentum;
import jmri.util.ThreadingUtil;

/**
 * Matches a loco's speed table to target speeds, from its speeds over a timed
 * Block: the speed profile tool's Match.
 * <p>
 * It sets the loco's momentum to 0, writes a straight-line speed table and
 * measures every step forward, works out the table from that
 * ({@link SpeedTableSearch}), then measures and corrects it, twice at most. It
 * trims reverse to match, if asked to, and last measures every step both ways,
 * which gives the loco its new speed profile. CVs are written in operations
 * mode, one at a time, with the loco standing.
 * <p>
 * However it ends, the momentum the loco had is put back, and what it ends
 * with says so. If a CV can't be written it stops, and says what has been.
 * <p>
 * Everything runs on the layout thread (Swing thread).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
class SpeedMatch {

    /**
     * What to match, and how.
     */
    static final class Options {
        /** The speeds wanted. */
        final SpeedTableSearch.Target target;
        /** The loco's momentum, to put back. */
        final StartingMomentum momentum;
        /** Whether its decoder is ESU's. */
        final boolean esu;
        /** Whether to trim reverse to match forward. */
        final boolean trimReverse;
        /** How long to warm the loco up for, in seconds. */
        final int warmUpSeconds;

        Options(@Nonnull SpeedTableSearch.Target target, @Nonnull StartingMomentum momentum, boolean esu,
                boolean trimReverse, int warmUpSeconds) {
            this.target = target;
            this.momentum = momentum;
            this.esu = esu;
            this.trimReverse = trimReverse;
            this.warmUpSeconds = warmUpSeconds;
        }
    }

    /**
     * Told how the match goes, on the layout thread (Swing thread).
     */
    interface Listener {

        /**
         * @param status what is being done
         */
        void status(@Nonnull String status);

        /**
         * The match is done: keep the loco's new speed profile.
         *
         * @param speeds forward and reverse speeds, mm/s, by throttle setting
         *               in thousandths
         */
        void profiled(@Nonnull SortedMap<Integer, float[]> speeds);

        /**
         * It is over, and the momentum has been put back or can't be.
         *
         * @param outcome how it went
         * @param details what the user should know of it, on several lines
         */
        void finished(@Nonnull String outcome, @Nonnull String details);
    }

    /** The passes that correct the table. */
    static final int PASSES = 2;
    private static final int NO_TRIM = 128;
    private static final int WARM_UP_STEP = 20;
    /** The least time a run is given to reach each sensor, in seconds. */
    static final double LEAST_TIMEOUT = 120.0;

    private final Programmer programmer;
    private final SpeedRuns runs;
    private final ThrottleSteps throttleSteps;
    private final double lengthMm;
    private final double timeoutSeconds;
    private final Options options;
    private final Listener listener;

    /** The time between two CV writes, as the speedometer's speed matchers leave. */
    int writeIntervalMs = 1800;
    /** How long a write may take to be answered. */
    int replyTimeoutMs = 10000;

    private final int[] steps;
    private final SpeedTableSearch search;
    private final double[] speeds = new double[SpeedTableSearch.STEPS + 1];
    private final double[] uncertainties = new double[SpeedTableSearch.STEPS + 1];
    // the CVs written, and their values
    private final Map<String, Integer> written = new LinkedHashMap<>();
    private final SortedMap<Integer, float[]> profile = new TreeMap<>();
    private final List<String> notes = new ArrayList<>();
    private boolean started = false;
    private boolean ending = false;
    private boolean momentumChanged = false;
    private long warmUntilNanos;
    private Timer timer;
    // the write waiting for its answer, or null
    private Write writing = null;
    private Runnable afterWrite = null;

    /** A CV being written, told once whether it was. */
    private final class Write implements ProgListener {
        final String cv;
        final int value;
        final Runnable then;

        Write(String cv, int value, Runnable then) {
            this.cv = cv;
            this.value = value;
            this.then = then;
        }

        @Override
        public void programmingOpReply(int v, int status) {
            ThreadingUtil.runOnLayoutEventually(() -> answered(this,
                    status == ProgListener.OK ? null : programmer.decodeErrorCode(status)));
        }
    }

    /**
     * @param programmer     an operations mode programmer for the loco
     * @param runs           runs the loco
     * @param throttleSteps  the throttle's speed steps
     * @param lengthMm       the length the loco is timed over, mm
     * @param timeoutSeconds the time the user allows a run to reach each
     *                       sensor, or 0 for none given
     * @param options        what to match
     * @param listener       told how it goes
     */
    SpeedMatch(@Nonnull Programmer programmer, @Nonnull SpeedRuns runs, @Nonnull ThrottleSteps throttleSteps,
            double lengthMm, double timeoutSeconds, @Nonnull Options options, @Nonnull Listener listener) {
        this(programmer, runs, throttleSteps, lengthMm, timeoutSeconds, options, listener, allSteps());
    }

    /** As above, measuring only some steps: the rest of the table goes between them. */
    SpeedMatch(Programmer programmer, SpeedRuns runs, ThrottleSteps throttleSteps, double lengthMm,
            double timeoutSeconds, Options options, Listener listener, int[] steps) {
        this.programmer = programmer;
        this.runs = runs;
        this.throttleSteps = throttleSteps;
        this.lengthMm = lengthMm;
        this.timeoutSeconds = timeoutSeconds;
        this.options = options;
        this.listener = listener;
        this.steps = steps.clone();
        search = new SpeedTableSearch(steps, throttleSteps.getPositions(), options.target);
    }

    private static int[] allSteps() {
        return java.util.stream.IntStream.rangeClosed(1, SpeedTableSearch.STEPS).toArray();
    }

    /**
     * Start, with the loco standing in the start Block.
     */
    void start() {
        if (started) {
            return;
        }
        started = true;
        Map<String, Integer> first = new LinkedHashMap<>();
        first.put("3", 0);
        first.put("4", 0);
        first.put("66", NO_TRIM);
        if (options.trimReverse) {
            first.put("95", NO_TRIM);
        }
        first.putAll(SpeedTableSearch.toCvs(search.getValues(), options.esu));
        write(first, () -> {
            warmUntilNanos = System.nanoTime() + options.warmUpSeconds * 1_000_000_000L;
            warmUp(true);
        });
    }

    /**
     * Stop the loco and the match. The momentum is then put back, and the
     * listener told once that is done.
     */
    void stop() {
        end(Bundle.getMessage("MatchStopped"), false);
    }

    private void warmUp(boolean forward) {
        long left = warmUntilNanos - System.nanoTime();
        if (left <= 0) {
            measureFirst();
            return;
        }
        listener.status(Bundle.getMessage("MatchWarmUp", left / 1_000_000_000L + 1));
        run(WARM_UP_STEP, forward, () -> {
            if (lastSpeed <= 0) {
                didNotMove(WARM_UP_STEP);
            } else {
                warmUp(!forward);
            }
        });
    }

    private double lastSpeed;
    private double lastUncertainty;

    /** Make a run at a step's setting, and then go on, unless the match has ended meanwhile. */
    private void run(int step, boolean forward, Runnable then) {
        double slowest = Math.max(search.getTarget(step), 0.1);
        double allowed = Math.max(Math.max(timeoutSeconds, LEAST_TIMEOUT), 3 * lengthMm / slowest);
        runs.run(throttleSteps.getSetting(step), forward, allowed, new SpeedRuns.Listener() {
            @Override
            public void measured(double speed, double uncertainty) {
                if (!ending) {
                    lastSpeed = speed;
                    lastUncertainty = uncertainty;
                    then.run();
                }
            }

            @Override
            public void failed(String reason) {
                end(reason, false);
            }
        });
    }

    private void didNotMove(int step) {
        end(Bundle.getMessage("MatchDidNotMove", step), false);
    }

    private static Deque<Integer> fastestFirst(List<Integer> list) {
        List<Integer> sorted = new ArrayList<>(list);
        sorted.sort(Collections.reverseOrder());
        return new ArrayDeque<>(sorted);
    }

    private List<Integer> stepList() {
        List<Integer> list = new ArrayList<>();
        for (int n : steps) {
            list.add(n);
        }
        return list;
    }

    private void measureFirst() {
        measure(Bundle.getMessage("MatchPassFirst"), fastestFirst(stepList()), true, () -> {
            search.first(speeds);
            writeTable(() -> check(1, search.getMatched()));
        });
    }

    /**
     * Measure steps forward, from the fastest down.
     *
     * @param stopAtRest true if once one is too slow to move the loco those
     *                   below it are taken to be too
     */
    private void measure(String pass, Deque<Integer> left, boolean stopAtRest, Runnable then) {
        Integer step = left.poll();
        if (step == null) {
            then.run();
            return;
        }
        listener.status(Bundle.getMessage("MatchMeasuring", pass, step, Bundle.getMessage("LabelTestStepFwd")));
        run(step, true, () -> {
            speeds[step] = lastSpeed;
            uncertainties[step] = lastUncertainty;
            if (lastSpeed <= 0 && step > SpeedTableSearch.STEPS / 2) {
                didNotMove(step);
                return;
            }
            if (lastSpeed <= 0 && stopAtRest) {
                left.forEach(n -> speeds[n] = 0);
                left.clear();
            }
            measure(pass, left, stopAtRest, then);
        });
    }

    private void check(int pass, List<Integer> toMeasure) {
        measure(Bundle.getMessage("MatchPassCheck", pass), fastestFirst(toMeasure), false, () -> {
            List<Integer> corrected = search.refine(speeds, uncertainties, toMeasure);
            if (corrected.isEmpty()) {
                trimReverse();
            } else {
                writeTable(() -> {
                    if (pass < PASSES) {
                        check(pass + 1, corrected);
                    } else {
                        trimReverse();
                    }
                });
            }
        });
    }

    private void trimReverse() {
        List<Integer> matched = search.getMatched();
        if (!options.trimReverse) {
            measureFinal(fastestFirst(stepList()));
            return;
        }
        int last = matched.size() - 1;
        Deque<Integer> three = new ArrayDeque<>(new java.util.LinkedHashSet<>(
                List.of(matched.get(last), matched.get(last / 2), matched.get(last / 6))));
        measureReverse(three, new ArrayList<>(), new ArrayList<>());
    }

    private void measureReverse(Deque<Integer> left, List<Double> forward, List<Double> reverse) {
        Integer step = left.poll();
        if (step == null) {
            int trim = SpeedTableSearch.reverseTrim(toArray(forward), toArray(reverse));
            write(Map.of("95", trim), () -> measureFinal(fastestFirst(stepList())));
            return;
        }
        listener.status(Bundle.getMessage("MatchMeasuring", Bundle.getMessage("MatchPassReverse"), step,
                Bundle.getMessage("LabelTestStepRev")));
        run(step, false, () -> {
            if (lastSpeed > 0 && speeds[step] > 0) {
                forward.add(speeds[step]);
                reverse.add(lastSpeed);
            }
            measureReverse(left, forward, reverse);
        });
    }

    private static double[] toArray(List<Double> list) {
        return list.stream().mapToDouble(Double::doubleValue).toArray();
    }

    private void measureFinal(Deque<Integer> left) {
        Integer step = left.poll();
        if (step == null) {
            complete();
            return;
        }
        String pass = Bundle.getMessage("MatchPassFinal");
        listener.status(Bundle.getMessage("MatchMeasuring", pass, step, Bundle.getMessage("LabelTestStepFwd")));
        run(step, true, () -> {
            speeds[step] = lastSpeed;
            uncertainties[step] = lastUncertainty;
            listener.status(Bundle.getMessage("MatchMeasuring", pass, step, Bundle.getMessage("LabelTestStepRev")));
            if (lastSpeed <= 0) {
                measureFinal(left); // too slow to move it: it still stands in the start Block
                return;
            }
            run(step, false, () -> {
                profile.put(Math.round(throttleSteps.getSetting(step) * 1000),
                        new float[]{(float) speeds[step], (float) lastSpeed});
                measureFinal(left);
            });
        });
    }

    private void complete() {
        listener.profiled(profile);
        List<String> outside = new ArrayList<>();
        for (int n : search.getMatched()) {
            if (search.isOutside(n, speeds[n], uncertainties[n])) {
                outside.add(speeds[n] <= 0 ? Bundle.getMessage("MatchStepNotMoving", n)
                        : Bundle.getMessage("MatchStepOutside", n,
                                String.format("%+.1f", 100 * (speeds[n] / search.getTarget(n) - 1))));
            }
        }
        if (!outside.isEmpty()) {
            notes.add(Bundle.getMessage("MatchOutside", String.join(", ", outside)));
        }
        if (search.getTop() < SpeedTableSearch.STEPS) {
            notes.add(Bundle.getMessage("MatchAboveHighest", search.getTop()));
        }
        end(Bundle.getMessage(outside.isEmpty() ? "MatchDone" : "MatchDoneOutside", outside.size()), true);
    }

    private void writeTable(Runnable then) {
        Map<String, Integer> changed = SpeedTableSearch.toCvs(search.getValues(), options.esu);
        changed.entrySet().removeIf(e -> e.getValue().equals(written.get(e.getKey())));
        write(changed, then);
    }

    /** Write CVs one after another, and then go on. */
    private void write(Map<String, Integer> cvs, Runnable then) {
        Deque<Map.Entry<String, Integer>> left = new ArrayDeque<>(cvs.entrySet());
        writeNext(left, then);
    }

    private void writeNext(Deque<Map.Entry<String, Integer>> left, Runnable then) {
        Map.Entry<String, Integer> next = left.poll();
        if (next == null) {
            then.run();
        } else {
            writeCv(next.getKey(), next.getValue(), () -> writeNext(left, then));
        }
    }

    private void writeCv(String cv, int value, Runnable then) {
        listener.status(Bundle.getMessage("MatchWriting", cv, value));
        if ("3".equals(cv) || "4".equals(cv)) {
            momentumChanged = true; // even if it is refused: the loco may have taken it
        }
        Write w = new Write(cv, value, then);
        writing = w;
        startTimer(replyTimeoutMs, () -> answered(w, Bundle.getMessage("MatchNoReply")));
        try {
            programmer.writeCV(cv, value, w);
        } catch (ProgrammerException ex) {
            answered(w, ex.getMessage());
        }
    }

    /** The write has been answered, or hasn't been in time: go on after the time to leave between two. */
    private void answered(Write w, @CheckForNull String error) {
        if (writing != w) {
            return;
        }
        writing = null;
        stopTimer();
        if (error == null) {
            written.put(w.cv, w.value);
        }
        Runnable after = afterWrite;
        if (after != null) {
            afterWrite = null;  // the match ended meanwhile
            startTimer(writeIntervalMs, after);
        } else if (error == null) {
            startTimer(writeIntervalMs, w.then);
        } else if (restoring) {
            if (restoreError == null) {
                restoreError = error;
            }
            startTimer(writeIntervalMs, w.then); // the other CV may still be written
        } else {
            log.warn("CV {} not written: {}", w.cv, error);
            end(Bundle.getMessage("MatchNotWritten", w.cv, error), false);
        }
    }

    private String outcome;
    private boolean completed;
    private boolean restoring = false;
    // why the momentum, or part of it, couldn't be put back, or null
    private String restoreError = null;

    /**
     * End the match, however it went: stop the loco, wait for a write being
     * made to be answered, and put the momentum back.
     */
    private void end(String how, boolean complete) {
        if (ending) {
            return;
        }
        ending = true;
        outcome = how;
        completed = complete;
        runs.cancel();
        if (writing != null) {
            afterWrite = this::restore;
        } else {
            stopTimer();
            startTimer(started && momentumChanged ? writeIntervalMs : 0, this::restore);
        }
    }

    private void restore() {
        restoring = true;
        if (!momentumChanged) {
            restored(null);
            return;
        }
        PowerManager power = InstanceManager.getNullableDefault(PowerManager.class);
        if (power != null && power.getPower() == PowerManager.OFF) {
            restored(Bundle.getMessage("MatchPowerOff"));
            return;
        }
        writeCv("3", options.momentum.getAcceleration(),
                () -> writeCv("4", options.momentum.getDeceleration(), () -> restored(restoreError)));
    }

    /** Say how it went, and how putting the momentum back did. */
    private void restored(@CheckForNull String error) {
        StringJoiner details = new StringJoiner("\n");
        details.add(outcome);
        notes.forEach(details::add);
        int cv3 = options.momentum.getAcceleration();
        int cv4 = options.momentum.getDeceleration();
        String how = outcome;
        if (momentumChanged) {
            String momentum = error == null ? Bundle.getMessage("MatchMomentumRestored", cv3, cv4)
                    : Bundle.getMessage("MatchMomentumNotRestored", cv3, cv4, error);
            details.add(momentum);
            how = outcome + " " + momentum;
            if (error != null) {
                log.warn("Speed matching: {}", momentum);
            }
        }
        written.remove("3");
        written.remove("4");
        if (written.isEmpty()) {
            details.add(Bundle.getMessage("MatchNothingWritten"));
        } else {
            StringJoiner cvs = new StringJoiner(", ");
            written.forEach((cv, value) -> cvs.add("CV " + cv + " = " + value)); // NOI18N
            details.add(Bundle.getMessage(completed ? "MatchWritten" : "MatchLeftWritten", cvs));
        }
        log.info("Speed matching: {}", details);
        listener.finished(how, details.toString());
    }

    private void startTimer(int ms, Runnable r) {
        stopTimer();
        timer = new Timer(ms, e -> r.run());
        timer.setRepeats(false);
        timer.start();
    }

    private void stopTimer() {
        if (timer != null) {
            timer.stop();
            timer = null;
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SpeedMatch.class);
}
