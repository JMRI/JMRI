package jmri.jmrit.throttle;

import java.util.ArrayList;
import java.util.List;

import jmri.InstanceManager;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Test simple functioning of ThrottleFrameManager
 *
 * @author Paul Bender Copyright (C) 2016
 */
public class ThrottleFrameManagerTest {

    @Test
    @DisabledIfHeadless
    public void testCtor() {

        // the constructor is private, but invoked by instance.
        ThrottleFrameManager frame = InstanceManager.getDefault(ThrottleFrameManager.class);
        Assertions.assertNotNull(frame, "exists");
        frame.showThrottlesList();
        JUnitUtil.disposeFrame(Bundle.getMessage("ThrottleListFrameTile"),true,true);
    }

    /** As before a layout of throttles is opened in place of the ones there are. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    @DisabledIfHeadless
    public void testEveryThrottleWindowIsClosed(int count) {
        ThrottleFrameManager manager = InstanceManager.getDefault(ThrottleFrameManager.class);
        List<ThrottleWindow> windows = new ArrayList<>();
        ThreadingUtil.runOnGUI(() -> {
            for (int i = 0; i < count; i++) {
                ThrottleWindow window = manager.createThrottleWindow();
                window.setVisible(true);
                windows.add(window);
            }
        });
        Assertions.assertEquals(count, manager.getNbThrottleControllersContainers());

        ThreadingUtil.runOnGUI(manager::requestAllThrottleWindowsDestroyed);
        Assertions.assertEquals(0, manager.getNbThrottleControllersContainers());
        for (ThrottleWindow window : windows) {
            Assertions.assertFalse(window.isDisplayable(), "closed");
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initDebugThrottleManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.resetWindows(false, false);
        JUnitUtil.tearDown();
    }
}
