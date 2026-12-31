package jmri.jmrit.entryexit;

import jmri.InstanceManager;
import jmri.util.JUnitUtil;

/**
 * Lets tests in other packages see how far the setting of routes is.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public final class EntryExitTestUtil {

    private EntryExitTestUtil() {
        // only static methods
    }

    /** Wait until every route asked for has been set or refused. */
    public static void waitUntilSet() {
        EntryExitPairs eep = InstanceManager.getDefault(EntryExitPairs.class);
        JUnitUtil.waitFor(() -> !eep.isSettingRoutes(), "route setting finished");
    }
}
