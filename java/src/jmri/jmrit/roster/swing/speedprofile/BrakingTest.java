package jmri.jmrit.roster.swing.speedprofile;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.swing.Timer;

import jmri.DccThrottle;
import jmri.Sensor;
import jmri.jmrit.roster.BrakingFit;
import jmri.jmrit.roster.RosterSpeedProfile;

/**
 * The speed profile tool's braking test: how a loco slows when told to stop,
 * with its decoder's own momentum.
 * <p>
 * The loco starts in the start Block, as for profiling. For each speed setting
 * it runs forward and then in reverse. In each run it is told to stop as it
 * enters the measured Block, and the time until it reaches the far end of that
 * Block is measured; the speed it was going comes from its speed profile.
 * After each run it is moved on slowly into the Block beyond the measured one,
 * ready to run back the other way. A run in which the loco stops before the
 * far end is not used: start from a higher speed or use a shorter Block. The
 * Blocks beyond the measured one must be long enough for the loco to stop in.
 * <p>
 * The runs are then fitted ({@link BrakingFit}) to give the deceleration and
 * the delay before the loco starts to slow, for each direction.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
class BrakingTest {

    /**
     * What the braking test tells the window running it.
     */
    interface Listener {

        /**
         * @param status what the test is doing
         */
        void status(@Nonnull String status);

        /**
         * The test has finished.
         *
         * @param forward     the fit of the forward runs, or null if none could be used
         * @param reverse     the fit of the reverse runs, or null if none could be used
         * @param stoppedShort the number of runs in which the loco stopped before the far end
         */
        void finished(@CheckForNull BrakingFit forward, @CheckForNull BrakingFit reverse, int stoppedShort);

        /**
         * The test has stopped without finishing.
         *
         * @param reason why
         */
        void failed(@Nonnull String reason);
    }

    private enum Phase {
        IDLE, RUNNING, BRAKING, SETTLING, MOVING_ON, DONE
    }

    private final DccThrottle throttle;
    private final RosterSpeedProfile profile;
    private final Sensor startSensor;
    private final Sensor blockSensor;
    private final Sensor finishSensor;
    private final float blockLengthMm;
    private final List<Float> settings;
    private final float slowSetting;
    private final Listener listener;
    private final LongSupplier clock;

    // the time allowed to reach the measured Block, and to cross it while braking
    int runTimeoutMs = 60000;
    int brakeTimeoutMs = 30000;
    // the time allowed for the loco to stop after a run
    int settleMs = 3000;

    private Phase phase = Phase.IDLE;
    private int index = 0;          // run number: settings[index / 2], forward if even
    private long commandNanos;
    private boolean reachedEnd;
    private Timer timer;
    private final List<BrakingFit.Run> forwardRuns = new ArrayList<>();
    private final List<BrakingFit.Run> reverseRuns = new ArrayList<>();
    private int stoppedShort = 0;

    private final PropertyChangeListener sensorListener = this::sensorChanged;

    /**
     * @param throttle      the loco's throttle
     * @param profile       the loco's speed profile, with speeds for the
     *                      settings in both directions
     * @param startSensor   the sensor of the start Block
     * @param blockSensor   the sensor of the measured Block
     * @param finishSensor  the sensor of the finish Block
     * @param blockLengthMm the length of the measured Block, mm
     * @param settings      the throttle settings to run at, 0 to 1
     * @param slowSetting   the throttle setting to move on at
     * @param listener      told how the test goes
     * @param clock         the time now, ns
     */
    BrakingTest(@Nonnull DccThrottle throttle, @Nonnull RosterSpeedProfile profile, @Nonnull Sensor startSensor,
            @Nonnull Sensor blockSensor, @Nonnull Sensor finishSensor, float blockLengthMm,
            @Nonnull List<Float> settings, float slowSetting, @Nonnull Listener listener,
            @Nonnull LongSupplier clock) {
        this.throttle = throttle;
        this.profile = profile;
        this.startSensor = startSensor;
        this.blockSensor = blockSensor;
        this.finishSensor = finishSensor;
        this.blockLengthMm = blockLengthMm;
        this.settings = new ArrayList<>(settings);
        this.slowSetting = slowSetting;
        this.listener = listener;
        this.clock = clock;
    }

    /**
     * Start the test, with the loco stopped in the start Block.
     */
    synchronized void start() {
        if (phase != Phase.IDLE) {
            return;
        }
        if (settings.isEmpty()) {
            fail(Bundle.getMessage("BrakingNoSettings"));
            return;
        }
        startSensor.addPropertyChangeListener(sensorListener);
        blockSensor.addPropertyChangeListener(sensorListener);
        finishSensor.addPropertyChangeListener(sensorListener);
        startRun();
    }

    /**
     * Stop the loco and the test.
     */
    synchronized void cancel() {
        if (phase == Phase.DONE || phase == Phase.IDLE) {
            return;
        }
        end();
        listener.failed(Bundle.getMessage("BrakingCancelled"));
    }

    boolean isForward() {
        return index % 2 == 0;
    }

    float setting() {
        return settings.get(index / 2);
    }

    private Sensor endSensor() {
        return isForward() ? finishSensor : startSensor;
    }

    private void startRun() {
        phase = Phase.RUNNING;
        reachedEnd = false;
        throttle.setIsForward(isForward());
        throttle.setSpeedSetting(setting());
        listener.status(Bundle.getMessage("BrakingRun", index + 1, settings.size() * 2,
                Bundle.getMessage(isForward() ? "LabelTestStepFwd" : "LabelTestStepRev"),
                Math.round(setting() * 100.0f)));
        startTimer(runTimeoutMs, () -> fail(Bundle.getMessage("BrakingNoBlock")));
    }

    private synchronized void sensorChanged(PropertyChangeEvent e) {
        if (!"KnownState".equals(e.getPropertyName())) {
            return;
        }
        Object source = e.getSource();
        boolean active = Integer.valueOf(Sensor.ACTIVE).equals(e.getNewValue());
        switch (phase) {
            case RUNNING:
                if (source == blockSensor && active) {
                    throttle.setSpeedSetting(0.0f);
                    commandNanos = clock.getAsLong();
                    phase = Phase.BRAKING;
                    startTimer(brakeTimeoutMs, this::stoppedShort);
                }
                break;
            case BRAKING:
                if (source == endSensor() && active) {
                    float sec = (clock.getAsLong() - commandNanos) / 1.0e9f;
                    BrakingFit.Run run = new BrakingFit.Run(profile.getSpeed(setting(), isForward()),
                            blockLengthMm, sec);
                    (isForward() ? forwardRuns : reverseRuns).add(run);
                    reachedEnd = true;
                    phase = Phase.SETTLING;
                    startTimer(settleMs, this::moveOn);
                }
                break;
            case SETTLING:
            case MOVING_ON:
                if (source == endSensor() && !active && reachedEnd) {
                    // through the Block beyond and out of it
                    fail(Bundle.getMessage("BrakingOverran", endSensor().getDisplayName()));
                } else if (phase == Phase.MOVING_ON && inEndBlock()) {
                    nextRun();
                }
                break;
            default:
                break;
        }
    }

    private synchronized void stoppedShort() {
        if (phase != Phase.BRAKING) {
            return;
        }
        stoppedShort++;
        phase = Phase.SETTLING;
        startTimer(settleMs, this::moveOn);
    }

    /**
     * Move the loco slowly on, until it is in the Block beyond the measured
     * one and out of the measured one.
     */
    private synchronized void moveOn() {
        if (phase != Phase.SETTLING) {
            return;
        }
        if (inEndBlock()) {
            nextRun();
            return;
        }
        phase = Phase.MOVING_ON;
        reachedEnd = reachedEnd || endSensor().getKnownState() == Sensor.ACTIVE;
        throttle.setIsForward(isForward());
        throttle.setSpeedSetting(slowSetting);
        listener.status(Bundle.getMessage("BrakingMovingOn"));
        startTimer(runTimeoutMs, () -> fail(Bundle.getMessage("BrakingNoBlock")));
    }

    private boolean inEndBlock() {
        return endSensor().getKnownState() == Sensor.ACTIVE && blockSensor.getKnownState() != Sensor.ACTIVE;
    }

    private void nextRun() {
        throttle.setSpeedSetting(0.0f);
        stopTimer();
        index++;
        if (index >= settings.size() * 2) {
            end();
            float delay = profile.getOverRunTimeForward() / 1000.0f;
            BrakingFit forward = BrakingFit.fit(forwardRuns, delay);
            BrakingFit reverse = BrakingFit.fit(reverseRuns, profile.getOverRunTimeReverse() / 1000.0f);
            listener.finished(forward, reverse, stoppedShort);
            return;
        }
        phase = Phase.SETTLING;
        // let the loco stop before going the other way
        startTimer(settleMs, () -> {
            synchronized (BrakingTest.this) {
                if (phase == Phase.SETTLING) {
                    startRun();
                }
            }
        });
    }

    private synchronized void fail(String reason) {
        if (phase == Phase.DONE) {
            return;
        }
        end();
        listener.failed(reason);
    }

    private void end() {
        phase = Phase.DONE;
        stopTimer();
        throttle.setSpeedSetting(0.0f);
        startSensor.removePropertyChangeListener(sensorListener);
        blockSensor.removePropertyChangeListener(sensorListener);
        finishSensor.removePropertyChangeListener(sensorListener);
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

    // for tests
    synchronized List<BrakingFit.Run> getRuns(boolean forward) {
        return new ArrayList<>(forward ? forwardRuns : reverseRuns);
    }

}
