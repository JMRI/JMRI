package jmri.jmrit.dispatcher;

import jmri.InstanceManager;

/**
 * Sets those of Dispatcher's options that only its own window can, for tests in
 * other packages.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public final class DispatcherOptionsForTests {

    private DispatcherOptionsForTests() {
        // only static methods
    }

    private static DispatcherFrame d() {
        return InstanceManager.getDefault(DispatcherFrame.class);
    }

    /**
     * @param on Hold Turnouts for Allocated Sections
     */
    public static void holdTurnouts(boolean on) {
        d().setHoldTurnouts(on);
    }

    /**
     * @param on Prevent Deadlock
     */
    public static void preventDeadlock(boolean on) {
        d().setPreventDeadlock(on);
    }

    /**
     * @param on Dispatcher's own three options to keep off track a Warrant, a
     *           route or a train coming up to it has
     */
    public static void keepOff(boolean on) {
        d().setKeepOffWarrantTrack(on);
        d().setKeepOffEntryExitRoutes(on);
        d().setKeepOffTrackAheadOfTrains(on);
    }
}
