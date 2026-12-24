package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicLong;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.jmrit.roster.DecoderMomentumUnits;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A loco's decoder followed through the speeds its throttle is sent, by a
 * clock the test moves on. The loco's roster file has CV3 2 and CV4 4.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class DecoderFollowerTest {

    private final AtomicLong nanos = new AtomicLong(1_000_000_000L);
    private DebugThrottle throttle;
    private RosterSpeedProfile profile;
    private float down; // seconds from full speed to a stand
    private float up; // seconds from a stand to full speed

    private void after(double seconds) {
        nanos.addAndGet((long) (seconds * 1.0e9));
    }

    @Test
    public void testSlowsToTheSpeedSentByItsMomentum() {
        throttle.setSpeedSetting(0.5f);
        DecoderFollower follower = new DecoderFollower(throttle, profile, nanos::get);
        assertEquals(0.5f, follower.getSetting(), 0.0f, "at the speed the throttle is set to when followed from");
        after(2.0);
        assertEquals(0.5f, follower.getSetting(), 0.0f, "and stays there");
        throttle.setSpeedSetting(0.2f);
        assertEquals(0.5f, follower.getSetting(), 0.0f, "sent a lower speed, it is still at its own");
        after(0.5);
        assertEquals(0.5f - 0.5f / down, follower.getSetting(), 0.0005f, "half a second on, part of the way");
        after(0.3 * down);
        assertEquals(0.2f, follower.getSetting(), 0.0f, "then at the speed sent");
        follower.dispose();
    }

    @Test
    public void testASpeedSentOnTheWayIsFollowedFromWhereItIs() {
        throttle.setSpeedSetting(0.5f);
        DecoderFollower follower = new DecoderFollower(throttle, profile, nanos::get);
        throttle.setSpeedSetting(0.1f);
        after(0.5);
        float partWay = 0.5f - 0.5f / down;
        // told to hold the speed it has got down to: it holds it
        throttle.setSpeedSetting(partWay);
        after(3.0);
        assertEquals(partWay, follower.getSetting(), 0.0005f, "holds the speed it was sent as it passed it");
        // and one above where it is: it speeds up to that by its CV3
        throttle.setSpeedSetting(0.5f);
        after(0.1);
        assertEquals(partWay + 0.1f / up, follower.getSetting(), 0.0005f, "speeding up by CV3");
        after(up);
        assertEquals(0.5f, follower.getSetting(), 0.0f, "to the speed sent");
        follower.dispose();
    }

    @Test
    public void testAnEmergencyStopStopsItAtOnce() {
        throttle.setSpeedSetting(0.5f);
        DecoderFollower follower = new DecoderFollower(throttle, profile, nanos::get);
        throttle.setSpeedSetting(-1.0f);
        assertEquals(0.0f, follower.getSetting(), 0.0f, "no momentum in an emergency stop");
        after(1.0);
        assertEquals(0.0f, follower.getSetting(), 0.0f);
        follower.dispose();
    }

    @Test
    public void testNotFollowedOnceDisposed() {
        throttle.setSpeedSetting(0.5f);
        int listeners = throttle.getPropertyChangeListeners().length;
        DecoderFollower follower = new DecoderFollower(throttle, profile, nanos::get);
        assertEquals(listeners + 1, throttle.getPropertyChangeListeners().length, "listens to the throttle");
        follower.dispose();
        assertEquals(listeners, throttle.getPropertyChangeListeners().length, "until it is disposed of");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(folder));
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initDebugThrottleManager();
        File dir = new File(Roster.getDefault().getRosterFilesLocation());
        Files.createDirectories(dir.toPath());
        Files.write(new File(dir, "Followed.xml").toPath(), ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<locomotive-config><locomotive id=\"Followed\" fileName=\"Followed.xml\" dccAddress=\"3\">"
                + "<values><CVvalue name=\"3\" value=\"2\"/><CVvalue name=\"4\" value=\"4\"/></values>"
                + "</locomotive></locomotive-config>\n").getBytes(StandardCharsets.UTF_8));
        RosterEntry re = new RosterEntry("Followed.xml");
        re.setId("Followed");
        profile = new RosterSpeedProfile(re);
        for (int i = 1; i <= 10; i++) {
            profile.setSpeed(i * 100, i * 30.0f, i * 30.0f);
        }
        re.setSpeedProfile(profile);
        down = DecoderMomentumUnits.decelerationSeconds(re);
        up = DecoderMomentumUnits.accelerationSeconds(re);
        throttle = new DebugThrottle(new DccLocoAddress(3, false),
                InstanceManager.getDefault(InternalSystemConnectionMemo.class));
        throttle.setIsForward(true);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
