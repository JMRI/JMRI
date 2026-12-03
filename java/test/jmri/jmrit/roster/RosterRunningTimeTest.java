package jmri.jmrit.roster;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.LocoAddress;
import jmri.LocoSpeedSource;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link RosterRunningTime}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class RosterRunningTimeTest {

    private static final long S = 1_000_000_000L;

    private final List<LocoSpeedSource.Listener> listeners = new ArrayList<>();
    private final LocoSpeedSource source = new LocoSpeedSource() {
        @Override
        public void addLocoSpeedListener(LocoSpeedSource.Listener listener) {
            listeners.add(listener);
        }

        @Override
        public void removeLocoSpeedListener(LocoSpeedSource.Listener listener) {
            listeners.remove(listener);
        }
    };
    private RosterEntry loco;
    private RosterRunningTime rt;
    private final LocoAddress address = new DccLocoAddress(3, false);

    private void speed(float speed, long seconds) {
        for (LocoSpeedSource.Listener l : new ArrayList<>(listeners)) {
            l.speedCommanded(address, speed, true, seconds * S);
        }
        JUnitUtil.waitFor(50);
    }

    @Test
    public void testOffByDefault() {
        assertFalse(InstanceManager.getDefault(RosterConfigManager.class)
                .isRecordRunningTime(jmri.profile.ProfileManager.getDefault().getActiveProfile()), "off by default");
        assertFalse(rt.isStarted());
        assertTrue(listeners.isEmpty(), "not listening");
    }

    @Test
    public void testRunningTimeAddedUp() {
        rt.start();
        assertEquals(1, listeners.size(), "listening to the source");
        speed(0.5f, 100);
        speed(0.8f, 130);           // still running
        speed(0.0f, 160);           // 60 s
        assertEquals(60, RosterRunningTime.getRunningSeconds(loco));
        speed(0.4f, 200);
        for (LocoSpeedSource.Listener l : new ArrayList<>(listeners)) {
            l.released(address, 290 * S); // 90 s
        }
        JUnitUtil.waitFor(() -> RosterRunningTime.getRunningSeconds(loco) == 150, "150 s");
        speed(0.0f, 400);           // not running: nothing
        assertEquals(150, RosterRunningTime.getRunningSeconds(loco));
    }

    @Test
    public void testAddressOfNoOrSeveralEntries() {
        rt.start();
        RosterEntry twin = new RosterEntry();
        twin.setId("Twin");
        twin.setDccAddress("3");
        twin.setProtocol(jmri.LocoAddress.Protocol.DCC_SHORT);
        Roster.getDefault().addEntry(twin);
        assertNull(RosterRunningTime.entryFor(address), "two entries with the address: can't tell which");
        Roster.getDefault().removeEntry(twin);
        assertSame(loco, RosterRunningTime.entryFor(address));
        assertNull(RosterRunningTime.entryFor(new DccLocoAddress(3, true)), "long 3 is another loco");
    }

    @Test
    public void testServiceDue() {
        rt.start();
        RosterRunningTime.setServiceIntervalHours(loco, 1);
        assertFalse(RosterRunningTime.isDueForService(loco));
        speed(0.5f, 0);
        speed(0.0f, 3600);
        assertEquals(3600, RosterRunningTime.getRunningSeconds(loco));
        assertTrue(RosterRunningTime.isDueForService(loco), "due after an hour");
        jmri.util.JUnitAppender.assertWarnMessageStartingWith("Loco3 is due for service");
        rt.serviced(loco);
        assertFalse(RosterRunningTime.isDueForService(loco), "not due once serviced");
        assertEquals(3600, RosterRunningTime.getServicedAtSeconds(loco));
        RosterRunningTime.setServiceIntervalHours(loco, 0);
        assertNull(loco.getAttribute(RosterRunningTime.SERVICE_INTERVAL_HOURS), "no interval: attribute removed");
    }

    @Test
    public void testPreferenceStartsAndStops() {
        RosterConfigManager m = InstanceManager.getDefault(RosterConfigManager.class);
        jmri.profile.Profile p = jmri.profile.ProfileManager.getDefault().getActiveProfile();
        m.setRecordRunningTime(p, true);
        assertTrue(rt.isStarted());
        m.setRecordRunningTime(p, false);
        assertFalse(rt.isStarted());
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws java.io.IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(folder);
        JUnitUtil.initRosterConfigManager();
        InstanceManager.store(source, LocoSpeedSource.class);
        loco = new RosterEntry();
        loco.setId("Loco3");
        loco.setDccAddress("3");
        loco.setProtocol(jmri.LocoAddress.Protocol.DCC_SHORT);
        Roster.getDefault().addEntry(loco);
        loco.ensureFilenameExists();
        loco.writeFile(null, null);
        rt = InstanceManager.getDefault(RosterRunningTime.class);
    }

    @AfterEach
    public void tearDown() {
        rt.stop();
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }
}
