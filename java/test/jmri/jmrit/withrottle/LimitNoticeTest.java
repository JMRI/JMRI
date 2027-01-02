package jmri.jmrit.withrottle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.jmrix.ThrottleSpeedLimits;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * The user of a WiThrottle device is told why JMRI holds the loco back: when
 * it is, and once for each reason.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class LimitNoticeTest {

    private static final DccLocoAddress LOCO = new DccLocoAddress(1234, true);

    private final List<String> told = new ArrayList<>();
    private final Object holder = new Object();
    private ThrottleSpeedLimits limits;
    private ThrottleController controller;

    @Test
    public void testToldOnceForEachReasonWhileHeldBack() {
        limits.setLimit(holder, LOCO, 0.4f, "B is held by Goods");
        assertEquals(List.of(), told, "it isn't held back: it is asked to stand");
        controller.setSpeed(100);
        limits.setLimit(holder, LOCO, 0.3f, "B is held by Goods");
        controller.setSpeed(110);
        assertEquals(List.of("JMRI slows loco 1234: B is held by Goods"), told, "once, as the limit goes down");
        limits.setLimit(holder, LOCO, 0.0f, "B is held by Goods");
        assertEquals("JMRI holds loco 1234 at stop: B is held by Goods", told.get(1));
        limits.setLimit(holder, LOCO, 0.0f, "C is held by Goods");
        assertEquals("JMRI holds loco 1234 at stop: C is held by Goods", told.get(2));
        limits.clearLimit(holder, LOCO);
        limits.setLimit(holder, LOCO, 0.0f, "C is held by Goods");
        assertEquals(4, told.size(), "told again when held again");
    }

    /** A limit one way only: told as the loco is turned that way. */
    @Test
    public void testOneWayOnly() {
        limits.setLimit(holder, LOCO, 0.0f, "B is held by Goods", false);
        controller.setDirection(true);
        controller.setSpeed(50);
        assertEquals(List.of(), told);
        controller.setDirection(false);
        assertEquals(List.of("JMRI holds loco 1234 at stop: B is held by Goods"), told);
    }

    @Test
    public void testNotToldOnceReleased() {
        controller.setSpeed(50);
        controller.addressRelease();
        limits.setLimit(holder, LOCO, 0.0f, "B is held by Goods");
        assertEquals(List.of(), told);
        assertEquals(0, limits.getPropertyChangeListeners(ThrottleSpeedLimits.PROPERTY_LIMIT).length, "listeners left");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initDebugThrottleManager();
        limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        controller = new ThrottleController('T', new ThrottleControllerListenerScaffold(),
                new ControllerInterfaceScaffold() {
            @Override
            public void sendInfoMessage(String message) {
                told.add(message);
            }
        });
        controller.setAddress(LOCO.getNumber(), true);
        // the throttle is found on another thread, and the limits are listened to last
        JUnitUtil.waitFor(() -> limits.getPropertyChangeListeners(ThrottleSpeedLimits.PROPERTY_LIMIT).length == 1,
                "throttle found");
    }

    @AfterEach
    public void tearDown() {
        controller.shutdownThrottle();
        JUnitUtil.tearDown();
    }

}
