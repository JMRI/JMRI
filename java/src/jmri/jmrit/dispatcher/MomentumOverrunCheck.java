package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.annotation.Nonnull;

import jmri.NamedBean;
import jmri.Section;
import jmri.TransitSection;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;

/**
 * Finds, as an automatic train starts, the Sections where its decoder's
 * momentum may carry it past the end of its trip.
 * <p>
 * A train whose decoder has deceleration momentum (CV4) keeps moving for a
 * time after it is told to stop. Where the train ends a trip, Dispatcher
 * allows for that in three ways: it stops the train at the Section's stopping
 * sensor, which the user has placed far enough back; it slows the train to a
 * stop from its speed profile (Stop by Speed Profile); or it stops the train
 * by distance, at the Section's stop point or the train's own stopping
 * distance, again from its speed profile. With none of these the train is
 * told to stop as it enters the Section, or as its tail leaves the Block
 * behind, and its momentum decides where it comes to rest: that can be
 * beyond the Section.
 * <p>
 * A train ends a trip in its Transit's end Section, unless it runs round
 * again without stopping (Reset When Done with no delay), and, with Reverse
 * at End, in its start Section too, running the other way.
 * <p>
 * This only finds and words the warnings; {@link AutoActiveTrain} logs them.
 * Nothing about how the train runs changes.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
final class MomentumOverrunCheck {

    private MomentumOverrunCheck() {
    }

    /**
     * Find where a train's momentum may carry it past the end of a trip.
     *
     * @param at                  the train
     * @param aat                 the train's automatic running
     * @param decelerationSeconds how long the train's decoder takes to stop
     *                            it from full speed; 0 if it has no momentum
     * @return a warning for each such Section; empty if there is none
     */
    @Nonnull
    static List<String> check(@Nonnull ActiveTrain at, @Nonnull AutoActiveTrain aat, double decelerationSeconds) {
        List<String> warnings = new ArrayList<>();
        if (!(decelerationSeconds > 0) || (aat.useSpeedProfile && aat.getStopBySpeedProfile())) {
            return warnings;
        }
        boolean runsOnAtEnd = at.getResetWhenDone() && !at.getReverseAtEnd()
                && at.getDelayedRestart() == ActiveTrain.NODELAY;
        for (TransitSection ts : at.getTransit().getTransitSectionList()) {
            Section s = ts.getSection();
            if (s == null) {
                continue;
            }
            if (!runsOnAtEnd && ts.getSequenceNumber() == at.getEndBlockSectionSequenceNumber()
                    && !stopsInTime(at, aat, s, ts.getDirection(), !aat.getRunInReverse())) {
                warnings.add(warning(at, s, decelerationSeconds));
            }
            if (at.getReverseAtEnd() && ts.getSequenceNumber() == at.getStartBlockSectionSequenceNumber()
                    && !stopsInTime(at, aat, s, opposite(ts.getDirection()), aat.getRunInReverse())) {
                warnings.add(warning(at, s, decelerationSeconds));
            }
        }
        return warnings;
    }

    /**
     * Whether Dispatcher allows for the train's momentum when it ends a trip
     * in a Section.
     *
     * @param at        the train
     * @param aat       the train's automatic running
     * @param s         the Section
     * @param direction the direction the train runs through it,
     *                  {@link Section#FORWARD} or {@link Section#REVERSE}
     * @param forward   true if the loco then runs forward
     * @return true if it stops at a stopping sensor or by distance
     */
    private static boolean stopsInTime(ActiveTrain at, AutoActiveTrain aat, Section s, int direction,
            boolean forward) {
        if (at.getUseStopSensor() && (direction == Section.REVERSE
                ? s.getReverseStoppingSensor() : s.getForwardStoppingSensor()) != null) {
            return true;
        }
        RosterEntry re = at.getRosterEntry();
        RosterSpeedProfile profile = (re == null) ? null : re.getSpeedProfile();
        if (profile == null || !(forward ? profile.hasForwardSpeeds() : profile.hasReverseSpeeds())) {
            return false;
        }
        return aat.getStopByDistanceMm() > 0.0f || s.getStopPointMm(direction) > 0.0f;
    }

    private static int opposite(int direction) {
        return direction == Section.REVERSE ? Section.FORWARD : Section.REVERSE;
    }

    private static String warning(ActiveTrain at, Section s, double decelerationSeconds) {
        return String.format(Locale.ROOT, "%s: its decoder's momentum (CV4: %.0f s from full speed to a stop) may carry it"
                + " past the end of Section %s, where it ends a trip. Nothing there allows for the momentum: %s,"
                + " and the train doesn't stop by its speed profile or by distance."
                + " To stop it in the Section, give the Section a stopping sensor; or, with a speed profile for the"
                + " loco, use Stop By Speed Profile, Stop by distance into destination section, or a stop point"
                + " on the Section.",
                at.getTrainName(), decelerationSeconds, s.getDisplayName(NamedBean.DisplayOptions.USERNAME_SYSTEMNAME),
                at.getUseStopSensor() ? "the Section has no stopping sensor for that direction"
                        : "the train doesn't use stopping sensors");
    }
}
