package jmri.jmrit.trainrecord;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.annotation.concurrent.Immutable;

import jmri.BasicRosterEntry;
import jmri.Block;
import jmri.InstanceManager;
import jmri.InvokeOnLayoutThread;
import jmri.LocoAddress;
import jmri.Path;
import jmri.TrainRecord;
import jmri.TrainRecord.FunctionChange;
import jmri.TrainRecord.SpeedCommand;
import jmri.TrainRecord.TrailEntry;
import jmri.implementation.TrainTrackingPreferences;
import jmri.jmrit.XmlFile;
import jmri.jmrit.roster.DecoderMomentumUnits;
import jmri.jmrit.roster.DecoderStartDelay;
import jmri.jmrit.roster.FunctionRole;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;

import org.jdom2.Element;
import org.jdom2.JDOMException;

/**
 * Estimates where a train's leading end is, from when it entered its Block
 * and the speed commands for its lead loco since, using that loco's speed
 * profile and decoder momentum. A train of several locos is taken to run as
 * its lead loco, the loco Dispatcher and Warrants drive, is commanded: the
 * other locos' commands are not used, as their speed settings belong to
 * their own speed profiles.
 * <p>
 * The estimate starts from the last time the leading end was seen to enter a
 * Block (the time its sensor first reported, as the record keeps it), and
 * adds the distance the loco would have run since, at the speeds its speed
 * profile gives for the settings commanded. A decoder doesn't change speed at
 * once: it ramps at the rate its momentum CVs set. Two runs are worked out,
 * one with the decoder's momentum and one with none, and the estimate is the
 * range between them; while the commanded speed is steady the two agree.
 * The run with the decoder's momentum is the likeliest, and is given as the
 * estimate's one best figure (see {@link TrainPositionEstimate#getBestMm()}).
 * The detected part is taken to have gone no further than the length of the
 * way on through the Block, since it hasn't been seen to enter the next
 * Block: the way from the Block it came from towards the neighbour its paths
 * are set for, as the Block's Routes tab gives it, or the Block's own length
 * where no length is set for the way. Where the paths set lead on to more
 * than one neighbour, or to none, the longest way on from where it came in is
 * taken, so that the estimate never stops short of where the train may be.
 * <p>
 * Detection sees wheels, not buffers: a Block's sensor reports when the
 * train's first detected wheel enters it, and the train's leading end is then
 * already its overhang further on. The estimate for a record adds the
 * overhang at the leading end (see {@link TrainOverhang}): small for a train
 * detected at that end, the rest of the train for one detected only at the
 * other, such as a loco propelling its train, and a range where its
 * detected part is isn't known.
 * <p>
 * There is no estimate when the record isn't placed, its leading end hasn't
 * been seen to enter a Block, its lead loco has no speed profile for the
 * direction, no speed command was known when the leading end entered the
 * Block, the commanded direction has changed since, as the train may then
 * have reversed, or its overhang at the leading end can't be known, as for a
 * train detected only at its other end whose length isn't known.
 * <p>
 * A loco doesn't always run at the speeds it was profiled at: it is cold, its
 * train is heavier, or it has worn. Train tracking times each crossing of a
 * Block made at a steady speed against the time the profile gives (see
 * {@link TrainTrackingMeasurements.Arrivals}). Once a train has made
 * {@link #MEASURED_CROSSINGS} such crossings, the estimate for its record
 * takes every speed from the profile times the ratio they give (see
 * {@link #speedRatio}), so a train measured to run a tenth slower than its
 * profile is estimated a tenth less far on. Until then the profile's speeds
 * are used as they are, and where a train's crossings vary, the ratio is
 * moved from the profile's speeds only as far as they are sure of it.
 * <p>
 * A detector takes time to report, so the train was already in the Block when
 * its sensor first reported. Where train tracking has measured how late a
 * Block's detector reports (see {@link DetectorDelays}), the estimate for a
 * record starts that much earlier. Without a detector's own delay given, the
 * figure is the least the delay can be, so the estimate is still no further
 * on than the train.
 * <p>
 * What is not yet taken into account: how far the measured speed can itself
 * be trusted: the range given is only the range decoder momentum leaves.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.1
 */
public final class TrainPositionEstimator {

    /** Seconds per unit of momentum CV, from NMRA S-9.2.2 (CV3 and CV4). */
    static final double SECONDS_PER_CV_UNIT = 0.896;

    /** Longest step when integrating a speed ramp, in seconds. */
    static final double RAMP_STEP_SECONDS = 0.05;

    /**
     * How many crossings at a steady speed a train must have had compared with
     * its lead loco's speed profile before the speed they give is used.
     *
     * @since 5.19.3
     */
    public static final int MEASURED_CROSSINGS = 5;

    /**
     * How many Blocks a train must have been compared with its speed profile
     * in before it is taken to run slower than its profile, where it hasn't
     * been compared {@link #MEASURED_CROSSINGS} times. One crossing made
     * late may be a stall; two that disagree are little gone by (see
     * {@link #speedRatio}).
     *
     * @since 5.19.4
     */
    public static final int MEASURED_BLOCKS_SLOWER = 2;

    /**
     * How far out a train's speed against its profile is taken to be while
     * it has been compared fewer than {@link #MEASURED_CROSSINGS} times, if
     * in one Block only, as a fraction: a Block's length as entered and its
     * detectors' delays are in every crossing of it. It falls with the
     * square root of the number of Blocks.
     *
     * @since 5.19.4
     */
    public static final double MEASURED_FEW_ERROR = 0.05;

    /**
     * The most a train's crossings may vary against its speed profile, as the
     * standard deviation of how late it arrived as a fraction of the time the
     * profile gave, for its speed to count as measured (see
     * {@link #isSpeedMeasured}). Crossings that vary more are not telling of
     * one speed for the train: a Block's length is wrong, a detector is
     * slow, or the loco is still warming up.
     *
     * @since 5.19.3
     */
    public static final double MEASURED_SPREAD = 0.05;

    /**
     * The least ratio of measured speed to profile speed that is used. A
     * train measured to run outside {@link #MEASURED_RATIO_MIN} to
     * {@link #MEASURED_RATIO_MAX} of its profile has something else wrong,
     * such as another loco's profile or the wrong scale, which a ratio does
     * not put right.
     *
     * @since 5.19.3
     */
    public static final double MEASURED_RATIO_MIN = 0.7;

    /**
     * The greatest ratio of measured speed to profile speed that is used
     * (see {@link #MEASURED_RATIO_MIN}).
     *
     * @since 5.19.3
     */
    public static final double MEASURED_RATIO_MAX = 1.4;

    private TrainPositionEstimator() {
    }

    /**
     * A loco's speed, in millimetres per second, at a speed setting and
     * direction, as its speed profile gives it.
     */
    public interface SpeedTable {

        /**
         * @param setting the speed setting, 0 to 1
         * @param forward true if the direction is forward
         * @return the speed in millimetres per second, 0 if not known
         */
        float getSpeed(float setting, boolean forward);
    }

    /**
     * A decoder's momentum: how long it takes to change its speed setting
     * over the whole range, accelerating and decelerating.
     */
    @Immutable
    public static final class Momentum {

        /** No momentum: the decoder changes speed at once. */
        public static final Momentum NONE = new Momentum(0, 0);

        private final double accelerationSeconds;
        private final double decelerationSeconds;

        /**
         * @param accelerationSeconds seconds to go from stopped to full speed
         * @param decelerationSeconds seconds to go from full speed to
         *                            stopped
         */
        public Momentum(double accelerationSeconds, double decelerationSeconds) {
            if (!(accelerationSeconds >= 0) || !(decelerationSeconds >= 0)) {
                throw new IllegalArgumentException("momentum times can't be negative");
            }
            this.accelerationSeconds = accelerationSeconds;
            this.decelerationSeconds = decelerationSeconds;
        }

        /**
         * Momentum from a decoder's CV3 and CV4. By NMRA S-9.2.2, the time to
         * change speed by one step is the CV's value times 0.896 seconds,
         * divided by the number of speed steps in use, so the whole range
         * takes the CV's value times 0.896 seconds, whatever the speed steps.
         * CV23 and CV24, which adjust momentum mostly for a decoder in a
         * consist, are not used, as Warrants don't use them: a roster entry
         * can't say what the decoders in a consist apply.
         *
         * @param cv3 CV3, the acceleration rate, 0 to 255
         * @param cv4 CV4, the deceleration rate, 0 to 255
         * @return the momentum
         */
        @Nonnull
        public static Momentum fromCvs(int cv3, int cv4) {
            return fromCvs(cv3, cv4, SECONDS_PER_CV_UNIT);
        }

        /**
         * Momentum from a decoder's CV3 and CV4, for a decoder whose units are
         * not NMRA S-9.2.2's, as {@link DecoderMomentumUnits} gives them.
         *
         * @param cv3            CV3, the acceleration rate, 0 to 255
         * @param cv4            CV4, the deceleration rate, 0 to 255
         * @param secondsPerUnit seconds over the whole range of speed for
         *                       each unit of the CVs
         * @return the momentum
         * @since 5.19.3
         */
        @Nonnull
        public static Momentum fromCvs(int cv3, int cv4, double secondsPerUnit) {
            return new Momentum(Math.max(0, Math.min(255, cv3)) * secondsPerUnit,
                    Math.max(0, Math.min(255, cv4)) * secondsPerUnit);
        }

        /**
         * Momentum from the CV3 and CV4 values in a roster entry's file, as
         * DecoderPro last read or wrote them, in the units of the entry's
         * decoder ({@link DecoderMomentumUnits}). A CV not in the file is
         * taken as 0, as the decoder's default; no file, as no momentum.
         *
         * @param entry the roster entry
         * @return the momentum
         */
        @Nonnull
        public static Momentum fromRoster(@Nonnull RosterEntry entry) {
            int[] cvs = rosterCvs(entry);
            if (cvs.length == 0) {
                return NONE;
            }
            return fromCvs(Math.max(0, cvs[0]), Math.max(0, cvs[1]),
                    DecoderMomentumUnits.secondsPerUnitAsDouble(entry));
        }

        /**
         * CV3 and CV4 as the roster entry's file has them.
         *
         * @return the two values, -1 for one not in the file; none if there
         *         is no file or it has no values
         */
        @Nonnull
        static int[] rosterCvs(@Nonnull RosterEntry entry) {
            String fileName = entry.getFileName();
            if (fileName == null || fileName.isEmpty()) {
                return new int[0];
            }
            File file = new File(Roster.getDefault().getRosterFilesLocation() + fileName);
            if (!file.isFile()) {
                return new int[0];
            }
            Element root;
            try {
                root = new XmlFile() {
                }.rootFromFile(file);
            } catch (IOException | JDOMException e) {
                log.warn("Can't read the momentum CVs from {}: {}", file, e.getMessage());
                return new int[0];
            }
            Element values = root.getChild("locomotive");
            values = values == null ? null : values.getChild("values");
            if (values == null) {
                return new int[0];
            }
            int[] cvs = {-1, -1};
            for (Element cv : values.getChildren("CVvalue")) {
                String name = cv.getAttributeValue("name");
                if ("3".equals(name)) {
                    cvs[0] = parse(cv.getAttributeValue("value"));
                } else if ("4".equals(name)) {
                    cvs[1] = parse(cv.getAttributeValue("value"));
                }
            }
            return cvs;
        }

        private static int parse(@CheckForNull String value) {
            if (value == null) {
                return 0;
            }
            try {
                return Integer.parseInt(value.trim());
            } catch (NumberFormatException e) {
                return 0;
            }
        }

        /**
         * @return seconds to go from stopped to full speed
         */
        public double getAccelerationSeconds() {
            return accelerationSeconds;
        }

        /**
         * @return seconds to go from full speed to stopped
         */
        public double getDecelerationSeconds() {
            return decelerationSeconds;
        }

        @Override
        public String toString() {
            return "Momentum[" + accelerationSeconds + " s up, " + decelerationSeconds + " s down]";
        }
    }

    /**
     * How fast a train runs against its lead loco's speed profile, from its
     * crossings of Blocks at a steady speed compared with the profile.
     * <p>
     * The ratio is moved from 1, the profile's own speeds, towards the ratio
     * the crossings give only as far as they are sure of it. Where they have
     * the train arriving late or early by d (see
     * {@link TrainTrackingMeasurements.Arrivals#getLateNow()}), and that may
     * be out by e (see
     * {@link TrainTrackingMeasurements.Arrivals#getLateError()}), the share
     * of d used is 1 - e&sup2; / d&sup2;, and none of it where d is no
     * bigger than e. That is all the way where the crossings agree, part of
     * the way where they vary, and not at all where what they give differs
     * from the profile by no more than they vary. So the ratio doesn't come
     * and go as crossings that vary pass a limit and fail it, and crossings
     * that can't tell the train from its profile leave the profile alone.
     * <p>
     * A train its crossings have running faster than its profile is taken to
     * do so from the first of them. One they have running slower is taken to
     * only once it has been compared in {@link #MEASURED_BLOCKS_SLOWER}
     * Blocks, or {@link #MEASURED_CROSSINGS} times: a crossing made late is
     * also what a stall looks like, or a decoder that picks up speed more
     * slowly than its CVs in the roster say, and a train taken to be slower
     * than it is runs past where it is to stop. Until there have been
     * {@link #MEASURED_CROSSINGS} crossings they are taken to be out by at
     * least {@link #MEASURED_FEW_ERROR} over the square root of the number
     * of Blocks they were of, so one crossing a little off the profile
     * changes nothing.
     *
     * @param arrivals the train's crossings compared with its profile, or
     *                 null if none have been
     * @return its speed as a fraction of the speed its profile gives: 0.9
     *         for a tenth slower; 1 when it isn't known: no crossing has
     *         been compared, they have it slower from fewer than
     *         {@link #MEASURED_BLOCKS_SLOWER} Blocks and fewer than
     *         {@link #MEASURED_CROSSINGS} crossings, or the ratio they give
     *         is outside {@link #MEASURED_RATIO_MIN} to
     *         {@link #MEASURED_RATIO_MAX}
     * @since 5.19.3
     */
    public static double speedRatio(@CheckForNull TrainTrackingMeasurements.Arrivals arrivals) {
        if (arrivals == null) {
            return 1;
        }
        int blocks = arrivals.getRecentBlocks();
        if (blocks == 0) {
            return 1;
        }
        boolean few = arrivals.getCount() < MEASURED_CROSSINGS;
        double late = arrivals.getLateNow();
        if ((late > 0 && few && blocks < MEASURED_BLOCKS_SLOWER) || !isRatioUsable(1 / (1 + late))) {
            return 1;
        }
        return 1 / (1 + late * TrainTrackingMeasurements.sure(late, lateError(arrivals)));
    }

    /** How far out what a train's crossings, one or more, say of its speed may be, as a fraction. */
    private static double lateError(@Nonnull TrainTrackingMeasurements.Arrivals arrivals) {
        double error = arrivals.getLateError();
        return arrivals.getCount() < MEASURED_CROSSINGS
                ? Math.max(error, MEASURED_FEW_ERROR / Math.sqrt(arrivals.getRecentBlocks())) : error;
    }

    /**
     * Whether a decoder had brought its loco to the speed last commanded by
     * a moment, as its commands and its momentum give it.
     *
     * @param commands the speed commands for the loco, oldest first
     * @param momentum the decoder's momentum
     * @param atNanos  the moment, on the {@link System#nanoTime()} scale
     * @return true if it had; false if it was still on its way there, if
     *         the command in force then is the first one known, with
     *         nothing before it to say what speed the loco came from, or if
     *         it was turned round less than the time its momentum takes to
     *         stop from full speed and reach it again before
     * @since 5.19.4
     */
    public static boolean isAtCommandedSpeed(@Nonnull List<SpeedCommand> commands, @Nonnull Momentum momentum,
            long atNanos) {
        List<SpeedCommand> cs = new ArrayList<>(commands);
        cs.removeIf(c -> c.getTimeNanos() > atNanos || c.isRelease());
        cs.sort(Comparator.comparingLong(SpeedCommand::getTimeNanos));
        if (cs.size() < 2) {
            return false;
        }
        // turned round: it came to a stand and set off again, which takes no longer than both its ramps in full
        int from = 0;
        for (int i = 1; i < cs.size(); i++) {
            if (cs.get(i).isForward() != cs.get(i - 1).isForward()) {
                from = i;
            }
        }
        if (from > 0) {
            double turning = momentum.getDecelerationSeconds() + momentum.getAccelerationSeconds();
            if ((atNanos - cs.get(from).getTimeNanos()) / 1e9 < turning) {
                return false;
            }
        }
        Ramp ramp = new Ramp(cs.get(from), (setting, forward) -> setting, true, momentum, atNanos, atNanos);
        for (int i = from + 1; i < cs.size(); i++) {
            ramp.advanceTo(cs.get(i).getTimeNanos());
            ramp.apply(cs.get(i));
        }
        ramp.advanceTo(atNanos);
        return Math.abs(ramp.setting - ramp.target) < 1e-6;
    }

    private static boolean isRatioUsable(double ratio) {
        return ratio >= MEASURED_RATIO_MIN && ratio <= MEASURED_RATIO_MAX;
    }

    /**
     * Whether a train's crossings agree on how fast it runs against its lead
     * loco's speed profile: there have been {@link #MEASURED_CROSSINGS}, they
     * vary by no more than {@link #MEASURED_SPREAD}, and the ratio they give
     * is within {@link #MEASURED_RATIO_MIN} to {@link #MEASURED_RATIO_MAX}.
     *
     * @param arrivals the train's crossings compared with its profile, or
     *                 null if none have been
     * @return true if they agree, so that {@link #speedRatio} is the speed
     *         measured, or close to it; false if what it gives is the
     *         profile's speed, or only part of the way from it to a speed
     *         its crossings don't agree on
     * @since 5.19.3
     */
    public static boolean isSpeedMeasured(@CheckForNull TrainTrackingMeasurements.Arrivals arrivals) {
        return arrivals != null && arrivals.getCount() >= MEASURED_CROSSINGS
                && arrivals.getSpread() <= MEASURED_SPREAD && isRatioUsable(1 / (1 + arrivals.getLateNow()));
    }

    /**
     * How fast a record's train is taken to run against its lead loco's speed
     * profile. Asking starts train tracking's measurements, if nothing has
     * yet.
     */
    @InvokeOnLayoutThread
    private static double measuredRatio(TrainRecord record) {
        return speedRatio(InstanceManager.getDefault(TrainTrackingMeasurements.class).getArrivals(record));
    }

    @InvokeOnLayoutThread
    private static boolean isSpeedMeasured(TrainRecord record) {
        return isSpeedMeasured(InstanceManager.getDefault(TrainTrackingMeasurements.class).getArrivals(record));
    }

    /**
     * When a train's first detected wheel entered a Block, from its trail
     * entry: when the Block's sensor first reported, less the time its
     * detector takes to report, as given or as measured (see
     * {@link DetectorDelays#getUsableDelay}). The figure measured is the
     * least the delay can be unless a detector's own delay has been given,
     * and only as much of it as the crossings it comes from are sure of.
     */
    @InvokeOnLayoutThread
    private static long enteredNanos(TrailEntry fix) {
        Double delay = InstanceManager.getDefault(TrainTrackingMeasurements.class).getDetectorDelays()
                .getUsableDelay(fix.getBlock());
        return delay == null ? fix.getTimeNanos() : fix.getTimeNanos() - (long) (delay * 1.0e9);
    }

    /**
     * The speeds a train is taken to run at: its lead loco's speed profile,
     * at the speed the train has been measured to run against it.
     */
    private static SpeedTable measuredSpeeds(RosterSpeedProfile profile, double ratio) {
        if (Double.compare(ratio, 1) == 0) {
            return profile::getSpeed;
        }
        return (setting, forward) -> (float) (profile.getSpeed(setting, forward) * ratio);
    }

    /**
     * Estimate where a train record's leading end is.
     *
     * @param record    the record
     * @param momentum  its lead loco's decoder momentum, as from
     *                  {@link Momentum#fromRoster}
     * @param nowNanos  the moment, on the {@link System#nanoTime()} scale
     * @return the estimate, or null if there is none (see the class
     *         description)
     */
    @CheckForNull
    @InvokeOnLayoutThread
    public static TrainPositionEstimate estimate(@Nonnull TrainRecord record, @Nonnull Momentum momentum,
            long nowNanos) {
        if (!record.isPlaced() || record.getLeadingEnd() == null) {
            return null;
        }
        List<TrailEntry> trail = record.getTrail();
        if (trail.isEmpty()) {
            return null;
        }
        TrailEntry fix = trail.get(trail.size() - 1);
        TrainRecord.End end = fix.getEnd();
        if (fix.getFrom() == null || end == null) {
            return null; // placed there, not seen to enter
        }
        BasicRosterEntry entry = record.getFirstRosterEntry();
        if (!(entry instanceof RosterEntry)) {
            return null;
        }
        RosterSpeedProfile profile = ((RosterEntry) entry).getSpeedProfile();
        LocoAddress lead = entry.getDccLocoAddress();
        if (profile == null || lead == null) {
            return null;
        }
        TrainOverhang overhang = TrainOverhang.of(record, end);
        if (overhang == null) {
            return null;
        }
        TrainPositionEstimate detected = estimate(fix.getBlock(), fix.getFrom(), end, enteredNanos(fix),
                PowerCuts.obeyed(record.getCommands(lead), fix.getBlock()),
                measuredSpeeds(profile, measuredRatio(record)), momentum, nowNanos);
        if (detected == null) {
            return null;
        }
        return new TrainPositionEstimate(detected.getBlock(), end, detected.getMinMm() + overhang.getMinMm(),
                detected.getUnlimitedMinMm() + overhang.getMinMm(), detected.getMaxMm() + overhang.getMaxMm(),
                detected.getBestMm() + (overhang.getMinMm() + overhang.getMaxMm()) / 2,
                detected.isLimitedByBlock(), detected.getMinSpeed(), detected.getMaxSpeed(), detected.getTimeNanos());
    }

    /**
     * The functions whose roles stop the loco, or may hold it at a speed it
     * had, whatever it is commanded: while one is on, a lower bound counts no
     * distance.
     */
    private static final Set<FunctionRole> HOLDING_ROLES =
            EnumSet.of(FunctionRole.BRAKE, FunctionRole.DRIVE_HOLD, FunctionRole.SHUNTING);

    /**
     * A lower bound on how far a train's leading end has gone into the Block
     * it was last seen to enter: a distance it has surely run, for those who
     * let track behind a train go only when its rear has surely left. The
     * estimate's own least distance is not one: it takes the loco to run as
     * its speed profile says, and a momentum CV not in its roster file as 0.
     * This takes, instead:
     * <ul>
     * <li>the speed profile's speeds divided by the arrival allowance of
     * Preferences &gt; Train Tracking (a train may run that much slower), or,
     * once the train has been timed over enough Blocks against its profile,
     * its own speed: the profile's, slower by how late it has arrived on
     * average and twice the spread of that, and never faster than the
     * profile;</li>
     * <li>its acceleration at the slower of the decoder's own units and the
     * NMRA's, with a CV3 not in the roster file taken as 255, the most, and
     * with CV3 taken as 255 while a function with the Load role is on; and
     * any slowing as at once;</li>
     * <li>from rest, no distance for the decoder's start delay, as its
     * settings give it; and, where they don't say, no distance at all after
     * a start from rest since the Block was entered, until the train is next
     * seen to enter one;</li>
     * <li>no distance while a function with the Brake, Drive Hold or
     * Shunting role is on, nor after the loco is released unless every cab's
     * commands to it will be heard.</li>
     * </ul>
     * Once track power is known to have gone off since it entered the Block,
     * no distance is counted from then until it is seen to enter the next.
     * Where there is no estimate (see the class description), the lower
     * bound is 0.
     *
     * @param record   the record
     * @param atNanos  the moment, on the {@link System#nanoTime()} scale
     * @return the distance in millimetres, 0 or more, the overhang at the
     *         leading end included, into the Block of the record's last trail
     *         entry
     * @since 5.19.3
     */
    @InvokeOnLayoutThread
    public static double leastGoneMm(@Nonnull TrainRecord record, long atNanos) {
        if (!record.isPlaced() || record.getLeadingEnd() == null) {
            return 0;
        }
        List<TrailEntry> trail = record.getTrail();
        if (trail.isEmpty()) {
            return 0;
        }
        TrailEntry fix = trail.get(trail.size() - 1);
        // without power it goes no further, and is not known to go on by itself when power is back
        long nowNanos = PowerCuts.sureUntil(fix.getBlock(), fix.getTimeNanos(), atNanos);
        TrainRecord.End end = fix.getEnd();
        BasicRosterEntry basic = record.getFirstRosterEntry();
        if (fix.getFrom() == null || end == null || !(basic instanceof RosterEntry)) {
            return 0;
        }
        RosterEntry entry = (RosterEntry) basic;
        RosterSpeedProfile profile = entry.getSpeedProfile();
        LocoAddress lead = entry.getDccLocoAddress();
        TrainOverhang overhang = TrainOverhang.of(record, end);
        if (profile == null || lead == null || overhang == null) {
            return 0;
        }
        List<FunctionChange> functions = record.getFunctionChanges(lead);
        LeastFigures figures = LeastFigures.of(entry);
        List<SpeedCommand> commands = leastCommands(record.getCommands(lead), functions, entry,
                figures.startDelayMs, fix.getTimeNanos());
        if (commands == null) {
            return 0; // started from rest since, with a start delay not known
        }
        double factor = leastSpeedFactor(record);
        TrainPositionEstimate least = estimate(fix.getBlock(), fix.getFrom(), end, fix.getTimeNanos(), commands,
                (setting, forward) -> (float) (profile.getSpeed(setting, forward) * factor),
                leastMomentum(entry, figures.cvs, functions), nowNanos);
        return least == null ? 0 : Math.max(0, least.getMinMm() + overhang.getMinMm());
    }

    /**
     * What a lower bound takes from a loco's roster file. Every train's is
     * worked out twice a second, while Blocks are held for the trains that may
     * still be in them, and a roster file can hold a thousand CVs: so it is
     * read once, and again only when the file has changed.
     */
    private static final class LeastFigures {

        private static final Map<RosterEntry, LeastFigures> KNOWN = new WeakHashMap<>();

        private final File file;
        private final long modified;
        private final long length;
        private final int[] cvs;
        private final float startDelayMs;

        private LeastFigures(RosterEntry entry, File file) {
            this.file = file;
            this.modified = file.lastModified(); // 0 if there is no file
            this.length = file.length();
            this.cvs = Momentum.rosterCvs(entry);
            this.startDelayMs = DecoderStartDelay.fromRoster(entry);
        }

        @InvokeOnLayoutThread
        static LeastFigures of(RosterEntry entry) {
            File file = new File(Roster.getDefault().getRosterFilesLocation() + entry.getFileName());
            LeastFigures last = KNOWN.get(entry);
            if (last == null || last.modified != file.lastModified() || last.length != file.length()
                    || !last.file.equals(file)) {
                last = new LeastFigures(entry, file);
                KNOWN.put(entry, last);
            }
            return last;
        }
    }

    /**
     * The share of its profile's speed a train surely runs at.
     *
     * @param record the record
     * @return more than 0, no more than 1
     */
    static double leastSpeedFactor(@Nonnull TrainRecord record) {
        TrainTrackingMeasurements.Arrivals arrivals = InstanceManager.getOptionalDefault(TrainTrackingMeasurements.class)
                .map(m -> m.getArrivals(record)).orElse(null);
        if (arrivals != null && arrivals.getCount() >= TrainTrackingAdvice.PROFILE_CROSSINGS
                && arrivals.getBlocks().size() >= TrainTrackingAdvice.PROFILE_BLOCKS) {
            double late = 1 + arrivals.getLate() + 2 * arrivals.getSpread();
            if (late > 0) {
                return Math.min(1, 1 / late);
            }
        }
        double allowance = InstanceManager.getOptionalDefault(TrainTrackingPreferences.class)
                .map(TrainTrackingPreferences::getArrivalAllowance)
                .orElse(TrainTrackingPreferences.DEFAULT_ARRIVAL_ALLOWANCE);
        return 1 / Math.max(TrainTrackingPreferences.MIN_ARRIVAL_ALLOWANCE, allowance);
    }

    /**
     * The momentum for a lower bound: accelerating at the slower of the
     * decoder's units and the NMRA's, with CV3 taken as 255 where the roster
     * file doesn't have it or a Load function has been on; slowing at once.
     */
    @Nonnull
    static Momentum leastMomentum(@Nonnull RosterEntry entry, @Nonnull List<FunctionChange> functions) {
        return leastMomentum(entry, Momentum.rosterCvs(entry), functions);
    }

    @Nonnull
    private static Momentum leastMomentum(RosterEntry entry, int[] cvs, List<FunctionChange> functions) {
        int cv3 = cvs.length == 0 || cvs[0] < 0 ? 255 : Math.min(255, cvs[0]);
        for (FunctionChange f : functions) {
            if (f.isOn() && entry.getFunctionRoles(f.getFunction()).contains(FunctionRole.LOAD)) {
                cv3 = 255;
            }
        }
        double perUnit = Math.max(SECONDS_PER_CV_UNIT, DecoderMomentumUnits.secondsPerUnit(entry));
        return new Momentum(cv3 * perUnit, 0);
    }

    /**
     * The commands as the loco surely obeys them, for a lower bound: speed 0
     * while a holding function is on, or after a release not followed, and a
     * start from rest put off by the decoder's start delay.
     *
     * @param commands   the commands for the lead loco, oldest first
     * @param functions  its function changes, oldest first
     * @param entry      its roster entry
     * @param delayMs    its start delay, ms; less than 0 if not known
     * @param fixNanos   when the Block was entered
     * @return the commands, or null if it started from rest after fixNanos
     *         with its start delay not known
     */
    @CheckForNull
    static List<SpeedCommand> leastCommands(@Nonnull List<SpeedCommand> commands,
            @Nonnull List<FunctionChange> functions, @Nonnull RosterEntry entry, float delayMs, long fixNanos) {
        if (commands.isEmpty()) {
            return commands;
        }
        // every moment something changes, in order: a command, or a holding function turned on or off
        List<Object> events = new ArrayList<>(commands);
        for (FunctionChange f : functions) {
            if (holds(entry, f.getFunction())) {
                events.add(f);
            }
        }
        events.sort(Comparator.comparingLong(TrainPositionEstimator::timeOf)); // stable: commands first at a tie
        Set<Integer> held = new java.util.HashSet<>();
        SpeedCommand commanded = null;
        boolean releasedUnheard = false;
        boolean moving = false; // surely running, its start delay passed
        SpeedCommand pending = null; // a start from rest, waiting for its start delay to pass
        List<SpeedCommand> out = new ArrayList<>();
        for (Object e : events) {
            long t = timeOf(e);
            if (pending != null && pending.getTimeNanos() <= t) {
                out.add(pending);
                pending = null;
                moving = true;
            }
            if (e instanceof FunctionChange) {
                FunctionChange f = (FunctionChange) e;
                if (f.isOn()) {
                    held.add(f.getFunction());
                } else {
                    held.remove(f.getFunction());
                }
            } else {
                SpeedCommand c = (SpeedCommand) e;
                if (c.isRelease()) {
                    releasedUnheard = !c.isHeardAfter();
                } else {
                    commanded = c;
                    releasedUnheard = false;
                }
            }
            if (commanded == null) {
                continue;
            }
            float speed = held.isEmpty() && !releasedUnheard && !commanded.isEmergencyStop()
                    ? Math.max(0, commanded.getSpeedSetting()) : 0;
            if (speed <= 0) {
                pending = null; // a start not yet made is called off
                moving = false;
                out.add(least(commanded, 0, t));
            } else if (moving) {
                out.add(least(commanded, speed, t));
            } else if (pending != null) {
                pending = least(commanded, speed, pending.getTimeNanos()); // still waiting to start
            } else {
                // a start from rest
                if (t > fixNanos && delayMs < 0) {
                    return null;
                }
                out.add(least(commanded, 0, t));
                pending = least(commanded, speed, t + (long) (Math.max(0, delayMs) * 1e6));
            }
        }
        if (pending != null) {
            out.add(pending);
        }
        return out;
    }

    private static SpeedCommand least(@Nonnull SpeedCommand c, float speed, long timeNanos) {
        return new SpeedCommand(c.getAddress(), speed, c.isForward(), false, timeNanos, c.getTime());
    }

    private static boolean holds(@Nonnull RosterEntry entry, int function) {
        for (FunctionRole r : entry.getFunctionRoles(function)) {
            if (HOLDING_ROLES.contains(r)) {
                return true;
            }
        }
        return false;
    }

    private static long timeOf(@Nonnull Object e) {
        return e instanceof FunctionChange ? ((FunctionChange) e).getTimeNanos() : ((SpeedCommand) e).getTimeNanos();
    }

    /**
     * Estimate where a train record's first detected wheel is, at its leading
     * end: the part of the train the next Block's detector sees, without its
     * overhang.
     *
     * @param record    the record
     * @param momentum  its lead loco's decoder momentum
     * @param nowNanos  the moment, on the {@link System#nanoTime()} scale
     * @return the estimate, or null if there is none (see the class
     *         description)
     */
    @CheckForNull
    @InvokeOnLayoutThread
    static TrainPositionEstimate estimateDetected(@Nonnull TrainRecord record, @Nonnull Momentum momentum,
            long nowNanos) {
        DetectedInputs inputs = detectedInputs(record, momentum);
        return inputs == null ? null : inputs.estimate(nowNanos);
    }

    /**
     * How much of the way through the Block before it a train's first detected
     * wheel is to be reckoned to have run, for it to have reached the Block it
     * was last seen to enter.
     */
    private static final double REACHED = 0.75;

    /**
     * Whether a train should have reached the Block it was last seen to enter
     * by when it was seen to: by the speeds its lead loco was sent since it
     * entered the Block before that one, and its speed profile, it had run
     * three quarters or more of the way through it. If so, a Block that is
     * soon shown empty again wasn't shown occupied by mistake.
     *
     * @param record the record
     * @return true if so; false if not, or if it can't be told, as with no
     *         estimate (see the class description) or a Block with no length
     * @since 5.19.4
     */
    @InvokeOnLayoutThread
    public static boolean shouldHaveReachedLastBlock(@Nonnull TrainRecord record) {
        List<TrailEntry> trail = record.getTrail();
        BasicRosterEntry entry = record.getFirstRosterEntry();
        if (trail.size() < 2 || !(entry instanceof RosterEntry)) {
            return false;
        }
        TrailEntry last = trail.get(trail.size() - 1);
        TrailEntry before = trail.get(trail.size() - 2);
        double length = lengthOn(before.getBlock(), before.getFrom());
        if (before.getBlock() != last.getFrom() || before.getEnd() != last.getEnd() || !(length > 0)) {
            return false;
        }
        DetectedInputs inputs = detectedInputs(record, before, Momentum.fromRoster((RosterEntry) entry));
        TrainPositionEstimate then = inputs == null ? null : inputs.estimate(last.getTimeNanos());
        return then != null && then.getBestMm() >= length * REACHED;
    }

    /**
     * Whether a train should just have gone through the Block it is in and
     * the one after it at a moment: by the speeds its lead loco was sent since
     * it entered its Block, and its speed profile, it had run about as far as
     * that, neither under three quarters of it nor over by a third.
     *
     * @param record   the record, of a train in one Block
     * @param next     the Block after that one
     * @param atNanos  the moment, on the {@link System#nanoTime()} scale
     * @return true if so; false if not, or if it can't be told, as with no
     *         estimate (see the class description) or a Block with no length
     * @since 5.19.4
     */
    @InvokeOnLayoutThread
    public static boolean shouldJustBeThrough(@Nonnull TrainRecord record, @Nonnull Block next, long atNanos) {
        DetectedInputs inputs = detectedInputs(record);
        if (inputs == null) {
            return false;
        }
        TrainPositionEstimate then = inputs.estimate(atNanos);
        if (then == null) {
            return false;
        }
        double here = lengthOn(inputs.block, inputs.from);
        double there = lengthOn(next, inputs.block);
        double ran = then.getUnlimitedMinMm();
        return here > 0 && there > 0 && ran >= (here + there) * REACHED && ran <= (here + there) / REACHED;
    }

    /**
     * Whether a train may have gone on out of the Block its leading end was
     * last seen to enter, going by the speeds its lead loco was sent and its
     * speed profile.
     *
     * @param record  the record
     * @param atNanos a moment, on the {@link System#nanoTime()} scale
     * @return true if so; false if not, or if it can't be told, as with no
     *         estimate (see the class description) or a Block with no length
     */
    @InvokeOnLayoutThread
    static boolean mayBePastItsBlock(@Nonnull TrainRecord record, long atNanos) {
        DetectedInputs inputs = detectedInputs(record);
        TrainPositionEstimate then = inputs == null ? null : inputs.estimate(atNanos);
        return then != null && then.isLimitedByBlock();
    }

    // as detectedInputs(record, momentum), with the momentum its lead loco's roster file gives, kept once read
    @CheckForNull
    @InvokeOnLayoutThread
    private static DetectedInputs detectedInputs(@Nonnull TrainRecord record) {
        BasicRosterEntry entry = record.getFirstRosterEntry();
        if (!(entry instanceof RosterEntry) || ((RosterEntry) entry).getSpeedProfile() == null) {
            return null;
        }
        RosterEntry lead = (RosterEntry) entry;
        String file = lead.getFileName();
        int[] cvs = file == null || file.isEmpty() ? new int[0] : LeastFigures.of(lead).cvs;
        return detectedInputs(record, cvs.length == 0 ? Momentum.NONE : Momentum.fromCvs(Math.max(0, cvs[0]),
                Math.max(0, cvs[1]), DecoderMomentumUnits.secondsPerUnitAsDouble(lead)));
    }

    /**
     * What an estimate of where a record's first detected wheel is, at its
     * leading end, is made from, as the record stands. It doesn't change, so
     * an estimate can be made from it on any thread, for any later moment,
     * until the record's trail, commands or locos change.
     */
    @Immutable
    static final class DetectedInputs {

        final Block block;
        final Block from;
        final TrainRecord.End end;
        final long reportedNanos;
        final long fixNanos;
        final double speedRatio;
        final boolean speedMeasured;
        private final List<SpeedCommand> commands;
        private final SpeedTable speeds;
        private final Momentum momentum;
        private final BlockBefore before; // null if nothing can be told from it

        DetectedInputs(Block block, Block from, TrainRecord.End end, long reportedNanos, long fixNanos,
                List<SpeedCommand> commands, SpeedTable speeds, double speedRatio, boolean speedMeasured,
                Momentum momentum, @CheckForNull BlockBefore before) {
            this.block = block;
            this.from = from;
            this.end = end;
            this.reportedNanos = reportedNanos;
            this.fixNanos = fixNanos;
            this.commands = List.copyOf(PowerCuts.obeyed(commands, block));
            this.speeds = speeds;
            this.speedRatio = speedRatio;
            this.speedMeasured = speedMeasured;
            this.momentum = momentum;
            this.before = before;
        }

        @CheckForNull
        TrainPositionEstimate estimate(long nowNanos) {
            return TrainPositionEstimator.estimate(block, from, end, fixNanos, commands, speeds, momentum, nowNanos);
        }

        /**
         * How far the train ran between two moments, wherever it was: the
         * first may be from before its leading end entered the Block.
         *
         * @return the distance in millimetres, by the likeliest run (with
         *         its decoder's momentum); null if its speed at the first
         *         moment isn't known, or its direction has changed since
         */
        @CheckForNull
        Double runMm(long fromNanos, long toNanos) {
            Ramp ramp = TrainPositionEstimator.run(commands, speeds, momentum, fromNanos, Math.max(fromNanos, toNanos));
            return ramp == null ? null : ramp.distanceWithMomentum;
        }

        /**
         * Where the first detected wheel is in its Block by when it entered
         * the Block before: a check on when it was seen to enter this one, as
         * that may have been late. The range is what its speed, as measured,
         * may be out by.
         *
         * @return the estimate; null if it can't be told, as where the
         *         train's speed hasn't been measured or it has stood still
         *         since, or if by it the wheel may be short of the Block
         */
        @CheckForNull
        TrainPositionEstimate estimateFromBlockBefore(long nowNanos) {
            if (before == null) {
                return null;
            }
            SpeedCommand then = null;
            for (SpeedCommand c : commands) {
                if (c.isRelease() || c.getTimeNanos() > nowNanos) {
                    continue;
                }
                if (c.getTimeNanos() <= before.enteredNanos) {
                    then = c;
                } else if (c.getSpeedSetting() <= 0) {
                    return null;
                }
            }
            Double ran = then == null || then.getSpeedSetting() <= 0 ? null : runMm(before.enteredNanos, nowNanos);
            TrainPositionEstimate now = estimate(nowNanos);
            if (ran == null || now == null) {
                return null;
            }
            double least = ran * (1 - before.error) - before.lengthMm;
            if (least < 0) {
                return null;
            }
            return new TrainPositionEstimate(block, end, least, least, ran * (1 + before.error) - before.lengthMm,
                    ran - before.lengthMm, false, now.getMinSpeed(), now.getMaxSpeed(), nowNanos);
        }
    }

    /**
     * Gather what an estimate for a record's first detected wheel is made
     * from.
     *
     * @param record   the record
     * @param momentum its lead loco's decoder momentum
     * @return the inputs, or null if there is no estimate (see the class
     *         description)
     */
    @CheckForNull
    @InvokeOnLayoutThread
    static DetectedInputs detectedInputs(@Nonnull TrainRecord record, @Nonnull Momentum momentum) {
        List<TrailEntry> trail = record.getTrail();
        return trail.isEmpty() ? null : detectedInputs(record, trail.get(trail.size() - 1), momentum);
    }

    // as above, from when the train entered one of the Blocks of its trail
    @CheckForNull
    @InvokeOnLayoutThread
    private static DetectedInputs detectedInputs(TrainRecord record, TrailEntry fix, Momentum momentum) {
        if (!record.isPlaced() || record.getLeadingEnd() == null) {
            return null;
        }
        BasicRosterEntry entry = record.getFirstRosterEntry();
        if (fix.getFrom() == null || fix.getEnd() == null || !(entry instanceof RosterEntry)) {
            return null;
        }
        RosterSpeedProfile profile = ((RosterEntry) entry).getSpeedProfile();
        LocoAddress lead = entry.getDccLocoAddress();
        if (profile == null || lead == null) {
            return null;
        }
        double ratio = measuredRatio(record);
        return new DetectedInputs(fix.getBlock(), fix.getFrom(), fix.getEnd(), fix.getTimeNanos(), enteredNanos(fix),
                record.getCommands(lead), measuredSpeeds(profile, ratio), ratio, isSpeedMeasured(record), momentum,
                blockBefore(record, fix, ratio));
    }

    /**
     * The Block a train's leading end crossed before the one it is in, for
     * {@link DetectedInputs#estimateFromBlockBefore}.
     */
    @Immutable
    private static final class BlockBefore {

        private final long enteredNanos;
        private final double lengthMm;
        private final double error; // how far out the train's speed may be, as a fraction

        BlockBefore(long enteredNanos, double lengthMm, double error) {
            this.enteredNanos = enteredNanos;
            this.lengthMm = lengthMm;
            this.error = error;
        }
    }

    /**
     * @param fix when the train's leading end entered the Block it is in
     * @return the Block that end crossed before that one; null if it wasn't
     *         seen to enter both, the length of the way through isn't known,
     *         or the train's speed hasn't been measured
     */
    @CheckForNull
    @InvokeOnLayoutThread
    private static BlockBefore blockBefore(TrainRecord record, TrailEntry fix, double ratio) {
        List<TrailEntry> trail = record.getTrail();
        int at = trail.indexOf(fix);
        if (at < 1) {
            return null;
        }
        TrailEntry before = trail.get(at - 1);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        TrainTrackingMeasurements.Arrivals arrivals = measurements.getArrivals(record);
        Block crossed = before.getBlock();
        if (arrivals == null || arrivals.getRecentBlocks() == 0 || crossed != fix.getFrom()
                || before.getEnd() != fix.getEnd() || before.getFrom() == null || before.getFrom() == fix.getBlock()
                || measurements.isGuessed(before) || measurements.isGuessed(fix)) {
            return null;
        }
        double length = crossed.getRouteLengthMm(before.getFrom(), fix.getBlock());
        if (!(length > 0)) {
            return null;
        }
        // where its crossings have it slower than it is taken to be, it may be that slow
        return new BlockBefore(enteredNanos(before), length,
                lateError(arrivals) + Math.max(0, arrivals.getLateNow() - (1 / ratio - 1)));
    }

    /**
     * Estimate where a train's detected part is, from when it entered a Block
     * and the speed commands for its loco: the distance its first detected
     * wheel has gone past the boundary, without the train's overhang.
     *
     * @param block    the Block the leading end entered
     * @param from     the Block it entered from, or null if not known
     * @param end      the end of the train that entered it
     * @param fixNanos when it entered, on the {@link System#nanoTime()} scale
     * @param commands the speed commands for the loco, including at least the
     *                 one in force when it entered
     * @param speeds   the loco's speed for each setting
     * @param momentum the decoder's momentum
     * @param nowNanos the moment to estimate for, on the same scale
     * @return the estimate, or null if there is none: no command was in force
     *         when it entered, the direction has changed since, or the speed
     *         table has no speeds for the direction
     */
    @CheckForNull
    public static TrainPositionEstimate estimate(@Nonnull Block block, @CheckForNull Block from,
            @Nonnull TrainRecord.End end, long fixNanos, @Nonnull List<SpeedCommand> commands,
            @Nonnull SpeedTable speeds, @Nonnull Momentum momentum, long nowNanos) {
        long now = Math.max(nowNanos, fixNanos);
        Ramp ramp = run(commands, speeds, momentum, fixNanos, now);
        if (ramp == null) {
            return null;
        }
        double withMomentum = ramp.distanceWithMomentum;
        double without = ramp.distanceWithout;
        double min = Math.min(withMomentum, without);
        double unlimitedMin = min;
        double max = Math.max(withMomentum, without);
        boolean limited = false;
        double length = lengthOn(block, from);
        if (length > 0 && max > length) {
            max = length;
            min = Math.min(min, length);
            limited = true;
        }
        double speedNow = ramp.speed(ramp.setting);
        double speedTarget = ramp.speed(ramp.target);
        // decoders have the momentum their CVs say: that run is the likeliest
        double best = Math.max(min, Math.min(withMomentum, max));
        return new TrainPositionEstimate(block, end, min, unlimitedMin, max, best, limited,
                Math.min(speedNow, speedTarget), Math.max(speedNow, speedTarget), now);
    }

    /**
     * Run a loco from one moment to another as its commands and its decoder's
     * momentum have it.
     *
     * @return the run, with the distances covered between the two moments;
     *         null if no command was in force at the first, the direction has
     *         changed since, or the speed table has no speeds for the
     *         direction
     */
    @CheckForNull
    private static Ramp run(@Nonnull List<SpeedCommand> commands, @Nonnull SpeedTable speeds,
            @Nonnull Momentum momentum, long fromNanos, long toNanos) {
        List<SpeedCommand> cs = new ArrayList<>(commands);
        cs.removeIf(c -> c.getTimeNanos() > toNanos);
        cs.sort(Comparator.comparingLong(SpeedCommand::getTimeNanos)); // stable: arrival order kept for ties
        int atFirst = -1;
        for (int i = 0; i < cs.size(); i++) {
            if (cs.get(i).getTimeNanos() <= fromNanos) {
                atFirst = i;
            }
        }
        if (atFirst < 0) {
            return null; // the speed at the first moment isn't known
        }
        boolean forward = cs.get(atFirst).isForward();
        for (int i = atFirst + 1; i < cs.size(); i++) {
            if (!cs.get(i).isRelease() && cs.get(i).isForward() != forward) {
                return null; // the direction has changed: it may have reversed
            }
        }
        if (!(speeds.getSpeed(1f, forward) > 0)) {
            return null; // no speeds for this direction
        }

        Ramp ramp = new Ramp(cs.get(0), speeds, forward, momentum, fromNanos, toNanos);
        for (int i = 1; i < cs.size(); i++) {
            ramp.advanceTo(cs.get(i).getTimeNanos());
            ramp.apply(cs.get(i));
        }
        ramp.advanceTo(toNanos);
        return ramp;
    }

    /**
     * How far a train entering a Block may go through it before it reaches
     * the next Block: the length of the way from the Block it came from to
     * the neighbour its paths are set for. Where the paths set lead on to
     * more than one neighbour, or to none, or where it came from isn't known,
     * the longest way that could be taken is used, so the result is never
     * less than the train may run. A way with no length set counts as the
     * Block's own length, as on the Block's Routes tab.
     *
     * @param block the Block entered
     * @param from  the Block it was entered from, or null if not known
     * @return the length, mm, or 0 if the Block has no length
     */
    public static double lengthOn(@Nonnull Block block, @CheckForNull Block from) {
        double longest = 0;
        double longestSet = 0;
        boolean anySet = false;
        for (Block.WayThrough w : block.getWaysThrough()) {
            Block on;
            if (from == null) {
                on = null;
            } else if (w.getOneEnd() == from) {
                on = w.getOtherEnd();
            } else if (w.getOtherEnd() == from) {
                on = w.getOneEnd();
            } else {
                continue;
            }
            double mm = block.getRouteLengthMm(w.getOneEnd(), w.getOtherEnd());
            longest = Math.max(longest, mm);
            if (on != null && isSet(block, from, on)) {
                anySet = true;
                longestSet = Math.max(longestSet, mm);
            }
        }
        if (anySet) {
            return longestSet;
        }
        return longest > 0 ? longest : block.getLengthMm();
    }

    /**
     * @return true if the Block's paths towards both neighbours are set
     */
    private static boolean isSet(Block block, Block a, Block b) {
        boolean toA = false;
        boolean toB = false;
        for (Path p : block.getPaths()) {
            if (p.getBlock() == a && block.isPathSet(p)) {
                toA = true;
            } else if (p.getBlock() == b && block.isPathSet(p)) {
                toB = true;
            }
        }
        return toA && toB;
    }

    /**
     * A decoder's speed setting ramping towards each commanded setting, and
     * the distances run within the time of interest, with and without the
     * ramp.
     */
    private static final class Ramp {

        private final SpeedTable speeds;
        private final boolean forward;
        private final Momentum momentum;
        private final long fromNanos;
        private final long toNanos;
        private long timeNanos;
        double setting;
        double target;
        double distanceWithMomentum = 0;
        double distanceWithout = 0;

        Ramp(SpeedCommand first, SpeedTable speeds, boolean forward, Momentum momentum, long fromNanos,
                long toNanos) {
            this.speeds = speeds;
            this.forward = forward;
            this.momentum = momentum;
            this.fromNanos = fromNanos;
            this.toNanos = toNanos;
            this.timeNanos = first.getTimeNanos();
            // the first command known: taken as reached, having nothing before it
            this.target = Math.max(0, first.getSpeedSetting());
            this.setting = target;
        }

        /**
         * A new command: an emergency stop stops the decoder at once.
         *
         * @param c the command
         */
        void apply(SpeedCommand c) {
            if (c.isRelease()) {
                return; // releasing commands nothing: the loco goes on
            }
            if (c.isEmergencyStop()) {
                setting = 0;
                target = 0;
            } else {
                target = c.getSpeedSetting();
            }
        }

        /**
         * Run on to a later time, towards the target.
         *
         * @param t1 the later time, on the {@link System#nanoTime()} scale
         */
        void advanceTo(long t1) {
            if (t1 <= timeNanos) {
                return;
            }
            double seconds = (t1 - timeNanos) / 1e9;
            double fullRange = target > setting ? momentum.getAccelerationSeconds()
                    : momentum.getDecelerationSeconds();
            double rampSeconds = fullRange * Math.abs(target - setting);
            double reached = Math.min(seconds, rampSeconds);
            long rampEnd = timeNanos + (long) (reached * 1e9);
            double settingAtEnd = rampSeconds > 0
                    ? setting + (target - setting) * (reached / rampSeconds) : target;
            // without momentum: the target all the way
            distanceWithout += speed(target) * overlapSeconds(timeNanos, t1);
            // with: the ramp, then the target
            distanceWithMomentum += rampDistance(timeNanos, setting, rampEnd, settingAtEnd);
            distanceWithMomentum += speed(settingAtEnd) * overlapSeconds(rampEnd, t1);
            setting = settingAtEnd;
            timeNanos = t1;
        }

        /** Distance while the setting moves in a straight line, within the time of interest. */
        private double rampDistance(long t0, double s0, long t1, double s1) {
            long a = Math.max(t0, fromNanos);
            long b = Math.min(t1, toNanos);
            if (b <= a) {
                return 0;
            }
            double span = t1 - t0;
            double sa = s0 + (s1 - s0) * ((a - t0) / span);
            double sb = s0 + (s1 - s0) * ((b - t0) / span);
            double seconds = (b - a) / 1e9;
            int n = Math.max(4, (int) Math.ceil(seconds / RAMP_STEP_SECONDS));
            double sum = 0;
            for (int i = 0; i < n; i++) {
                double x0 = sa + (sb - sa) * i / n;
                double x1 = sa + (sb - sa) * (i + 1) / n;
                sum += (speed(x0) + speed(x1)) / 2;
            }
            return sum * seconds / n;
        }

        private double overlapSeconds(long t0, long t1) {
            long a = Math.max(t0, fromNanos);
            long b = Math.min(t1, toNanos);
            return b > a ? (b - a) / 1e9 : 0;
        }

        double speed(double s) {
            return s <= 0 ? 0 : Math.max(0, speeds.getSpeed((float) Math.min(1, s), forward));
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TrainPositionEstimator.class);
}
