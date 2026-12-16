package jmri.jmrit.simulation;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import jmri.InvokeOnAnyThread;
import jmri.InvokeOnLayoutThread;
import jmri.jmrit.display.layoutEditor.LayoutTrack;
import jmri.jmrit.display.layoutEditor.LayoutTurntable;

/**
 * Which way round each turntable's bridge is, on one simulated layout. JMRI
 * commands only which ray a turntable lines up with, not which end of the
 * bridge goes to it, so the simulator keeps this itself: the angle that end
 * A of the bridge faces. End A is the end the panel draws long when the
 * turntable is first seen lined up; end B is the other.
 * <p>
 * Each time a turntable is seen lined up with a new ray, its bridge turns as
 * {@link LayoutTurntable#getBridgeTurn()} says: with
 * {@link jmri.jmrit.display.layoutEditor.LayoutTurntable.BridgeTurn#LONG_END_TO_RAY}, end A goes to the ray;
 * with {@link jmri.jmrit.display.layoutEditor.LayoutTurntable.BridgeTurn#SHORTER_WAY}, whichever end is
 * nearer the ray goes to it (end A if both are as near). A train on the
 * bridge keeps facing the same end, so after a turn it may have to change
 * direction to leave by the ray it was turned to, as on a real turntable.
 * <p>
 * Kept for the life of the simulated layout, through new copies of its
 * configuration. A turntable is watched only while a train is placed, so
 * turns made while none is are taken as one turn, from where the bridge was
 * last seen to where it is now.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
final class BridgeEnds {

    /** The angle end A faces, in degrees from 0 to 360, by turntable. */
    private final Map<LayoutTrack, Double> endA = new ConcurrentHashMap<>();

    /**
     * The turntable is lined up with the ray at this angle: its bridge turns
     * to it, if it isn't there already.
     *
     * @param turntable the turntable
     * @param rayAngle  the ray's angle, degrees
     * @param turn      how the bridge turns
     */
    @InvokeOnLayoutThread
    void linedUp(@Nonnull LayoutTrack turntable, double rayAngle, @Nonnull LayoutTurntable.BridgeTurn turn) {
        double ray = normal(rayAngle);
        endA.compute(turntable, (t, was) -> {
            if (was == null || turn == LayoutTurntable.BridgeTurn.LONG_END_TO_RAY || apart(was, ray) <= 90.0) {
                return ray;
            }
            return normal(ray + 180.0); // end B is nearer: it goes to the ray
        });
    }

    /**
     * Which end of the bridge faces a ray the bridge is lined up with.
     *
     * @param turntable the turntable
     * @param rayAngle  the ray's angle, degrees
     * @return 0 for end A, 1 for end B; end A if the turntable has not been
     *         seen lined up
     */
    @InvokeOnAnyThread
    int endFacing(@Nonnull LayoutTrack turntable, double rayAngle) {
        Double a = endA.get(turntable);
        return (a == null || apart(a, normal(rayAngle)) <= 90.0) ? 0 : 1;
    }

    /**
     * The angle one end of the bridge faces.
     *
     * @param turntable the turntable
     * @param end       0 for end A, 1 for end B
     * @return the angle, degrees, or NaN if the turntable has not been seen
     *         lined up
     */
    @InvokeOnAnyThread
    double angleOf(@Nonnull LayoutTrack turntable, int end) {
        Double a = endA.get(turntable);
        return (a == null) ? Double.NaN : normal(a + 180.0 * end);
    }

    /**
     * @param a an angle, degrees, from 0 to 360
     * @param b another
     * @return how far apart they are, the shorter way round, from 0 to 180
     */
    static double apart(double a, double b) {
        double d = Math.abs(a - b) % 360.0;
        return (d > 180.0) ? 360.0 - d : d;
    }

    private static double normal(double angle) {
        return ((angle % 360.0) + 360.0) % 360.0;
    }
}
