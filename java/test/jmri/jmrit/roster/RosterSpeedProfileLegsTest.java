package jmri.jmrit.roster;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import jmri.DccLocoAddress;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.jmrit.roster.RosterSpeedProfile.SpeedLeg;
import jmri.jmrit.roster.RosterSpeedProfile.SpeedSetting;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.FileUtil;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A run planned in legs: speeds held over distances, and slowings between
 * them. Each plan is followed through here as a decoder would follow it, by
 * a model written for the test: its setting falls towards each setting it is
 * sent at the rate its CV4 gives, or at once with no momentum.
 * <p>
 * The profile is 300 mm/s at full setting, in proportion below. The run is
 * from 150 mm/s: held for 300 mm, slowed to 60 mm/s over 200 mm, held for
 * 120 mm, slowed to 15 mm/s over 30 mm, held for 30 mm: 680 mm in all.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class RosterSpeedProfileLegsTest {

    private static final float FULL = 300.0f;
    private static final List<SpeedLeg> LEGS = Arrays.asList(new SpeedLeg(150.0f, 300.0f), new SpeedLeg(60.0f, 200.0f),
            new SpeedLeg(60.0f, 120.0f), new SpeedLeg(15.0f, 30.0f), new SpeedLeg(15.0f, 30.0f));

    /**
     * A roster entry with a speed profile.
     *
     * @param cv4 the CV4 value in its file, or -1 for a roster entry with no
     *            file, whose decoder's momentum isn't known
     */
    private static RosterEntry loco(String id, int cv4) throws IOException {
        RosterEntry re;
        if (cv4 < 0) {
            re = new RosterEntry();
        } else {
            File dir = new File(Roster.getDefault().getRosterFilesLocation());
            FileUtil.createDirectory(dir);
            Files.write(new File(dir, id + ".xml").toPath(), ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<locomotive-config><locomotive id=\"" + id + "\" fileName=\"" + id + ".xml\" dccAddress=\"3\">"
                    + "<values><CVvalue name=\"3\" value=\"2\"/><CVvalue name=\"4\" value=\"" + cv4 + "\"/></values>"
                    + "</locomotive></locomotive-config>\n").getBytes(StandardCharsets.UTF_8));
            re = new RosterEntry(id + ".xml");
        }
        re.setId(id);
        RosterSpeedProfile sp = new RosterSpeedProfile(re);
        for (int i = 1; i <= 10; i++) {
            sp.setSpeed(i * 100, i * FULL / 10, i * FULL / 10);
        }
        re.setSpeedProfile(sp);
        return re;
    }

    private static DccThrottle throttleAtHalf() {
        DebugThrottle t = new DebugThrottle(new DccLocoAddress(3, false),
                InstanceManager.getDefault(InternalSystemConnectionMemo.class));
        t.setIsForward(true);
        t.setSpeedSetting(0.5f);
        return t;
    }

    private static List<SpeedSetting> plan(RosterEntry re, DccThrottle t, List<SpeedLeg> legs, boolean thenStop) {
        RosterSpeedProfile sp = re.getSpeedProfile();
        sp.setTestMode(true);
        sp.setMinMaxLimits(0.0f, 1.0f);
        sp.planLegsOverDistance(t, 150.0f, -1.0f, legs, thenStop);
        List<SpeedSetting> plan = new ArrayList<>(sp.getSpeedStepTrace());
        sp.cancelSpeedChange();
        return plan;
    }

    /**
     * Follow a plan through from half setting as a decoder would.
     *
     * @param decelerationSeconds the time the decoder takes to bring its
     *                            setting down from full to nothing; 0 for a
     *                            decoder with no momentum
     * @return where the loco is as each command is sent, mm, and after the
     *         last, where it first is at or below the settings 0.2 and 0.05
     */
    private static double[] follow(List<SpeedSetting> plan, double decelerationSeconds) {
        double[] where = new double[plan.size() + 2];
        Arrays.fill(where, Double.NaN);
        double setting = 0.5;
        double mm = 0;
        double ms = 0.25; // a quarter of a millisecond at a time
        for (int i = 0; i < plan.size(); i++) {
            where[i] = mm;
            SpeedSetting command = plan.get(i);
            for (double t = 0; t < command.getDuration(); t += ms) {
                setting = (decelerationSeconds <= 0 || setting <= command.getSpeedStep()) ? command.getSpeedStep()
                        : Math.max(command.getSpeedStep(), setting - ms / 1000 / decelerationSeconds);
                mm += setting * FULL * ms / 1000;
                if (Double.isNaN(where[plan.size()]) && setting <= 0.2 + 0.004) {
                    where[plan.size()] = mm;
                }
                if (Double.isNaN(where[plan.size() + 1]) && setting <= 0.05 + 0.004) {
                    where[plan.size() + 1] = mm;
                }
            }
        }
        return where;
    }

    /**
     * A decoder that follows each command at once: the commands cover each
     * leg, and the stop is sent at the end of the last.
     */
    @Test
    public void testLegsWithNoMomentum() throws IOException {
        List<SpeedSetting> plan = plan(loco("NoMomentum", -1), throttleAtHalf(), LEGS, true);
        assertEquals(0.5f, plan.get(0).getSpeedStep(), 0.004f, "holds 150 mm/s first");
        assertEquals(2000, plan.get(0).getDuration(), 5, "for the 300 mm, 2 s");
        assertEquals(0.0f, plan.get(plan.size() - 1).getSpeedStep(), 0.0f, "ends with the stop");
        double[] where = follow(plan, 0);
        assertEquals(680.0, where[plan.size() - 1], 10.0, "the stop is sent at the end of the last leg");
        assertEquals(500.0, where[plan.size()], 12.0, "at 60 mm/s by the end of the slowing to it");
        assertEquals(650.0, where[plan.size() + 1], 12.0, "at 15 mm/s by the end of the slowing to it");
    }

    /**
     * A decoder with momentum (CV4 4) lags each command. It is still at each
     * speed by the end of its leg, each speed is held from where it is
     * reached, and the stop is sent at the end of the last leg.
     */
    @Test
    public void testLegsAllowForDecoderMomentum() throws IOException {
        RosterEntry re = loco("Momentum", 4);
        double seconds = DecoderMomentumUnits.decelerationSeconds(re);
        assertTrue(seconds > 1.0, "a decoder with momentum");
        List<SpeedSetting> plan = plan(re, throttleAtHalf(), LEGS, true);
        double[] where = follow(plan, seconds);
        assertEquals(680.0, where[plan.size() - 1], 12.0, "the stop is sent at the end of the last leg");
        assertTrue(where[plan.size()] <= 505.0, "at 60 mm/s by 500 mm: at " + where[plan.size()]);
        assertTrue(where[plan.size() + 1] <= 655.0, "at 15 mm/s by 650 mm: at " + where[plan.size() + 1]);
    }

    @Test
    public void testLeftAtTheLastSpeed() throws IOException {
        RosterEntry re = loco("NoMomentum", -1);
        List<SpeedSetting> plan = plan(re, throttleAtHalf(), LEGS, false);
        SpeedSetting last = plan.get(plan.size() - 1);
        assertEquals(0.05f, last.getSpeedStep(), 0.004f, "ends at 15 mm/s, not told to stop");
        // the speed step sent is a little under 15 mm/s
        assertEquals(30.0f / re.getSpeedProfile().getSpeed(last.getSpeedStep(), true) * 1000.0f, last.getDuration(), 2.0f,
                "held for the last 30 mm");
    }

    /**
     * How far the decoder itself takes to slow the loco, sent a lower speed
     * at once: its setting falls at the rate its CV4 gives.
     */
    @Test
    public void testDecoderSlowingDistance() throws IOException {
        RosterEntry re = loco("Momentum", 4);
        double seconds = DecoderMomentumUnits.decelerationSeconds(re);
        DccThrottle t = throttleAtHalf();
        // from setting 0.5 to 0.2 takes 0.3 of the time from full to nothing, at a mean of 105 mm/s
        assertEquals(0.3 * seconds * 105.0, re.getSpeedProfile().getDecoderSlowingDistance(t, 150.0f, 60.0f),
                0.02 * seconds * 105.0);
        // to a stand, from 0.05: 0.05 of the time at a mean of 7.5 mm/s
        assertEquals(0.05 * seconds * 7.5, re.getSpeedProfile().getDecoderSlowingDistance(t, 15.0f, 0.0f),
                0.02 * seconds * 7.5 + 0.5);
        assertEquals(0.0f, re.getSpeedProfile().getDecoderSlowingDistance(t, 60.0f, 150.0f), 0.0f, "not slowing");
        assertEquals(0.0f, loco("NoMomentum", -1).getSpeedProfile().getDecoderSlowingDistance(t, 150.0f, 60.0f), 0.0f,
                "momentum not known");
    }

    /**
     * Where a decoder's setting has got to, a time after it was sent another:
     * down at the rate its CV4 gives, up at the rate its CV3 gives (2, in the
     * file), and no further than the setting sent.
     */
    @Test
    public void testDecoderSettingAfter() throws IOException {
        RosterEntry re = loco("Momentum", 4);
        RosterSpeedProfile sp = re.getSpeedProfile();
        float down = DecoderMomentumUnits.decelerationSeconds(re);
        float up = DecoderMomentumUnits.accelerationSeconds(re);
        assertEquals(2.0f * down, 4.0f * up, 0.001f, "CV3 is 2 and CV4 is 4");
        DccThrottle t = throttleAtHalf();
        assertEquals(0.5f - 0.5f / down, sp.getDecoderSettingAfter(t, 0.5f, 0.2f, 0.5f), 0.0005f, "slowing by CV4");
        assertEquals(0.2f, sp.getDecoderSettingAfter(t, 0.5f, 0.2f, 0.3f * down + 0.1f), 0.0f, "no lower than it is sent");
        assertEquals(0.2f + 0.2f / up, sp.getDecoderSettingAfter(t, 0.2f, 0.5f, 0.2f), 0.0005f, "speeding up by CV3");
        assertEquals(0.5f, sp.getDecoderSettingAfter(t, 0.2f, 0.5f, 0.3f * up + 0.1f), 0.0f, "no higher than it is sent");
        assertEquals(0.5f, sp.getDecoderSettingAfter(t, 0.5f, 0.2f, 0.0f), 0.0f, "no time has passed");
        assertEquals(0.3f, sp.getDecoderSettingAfter(t, 0.3f, 0.3f, 5.0f), 0.0f, "at the setting sent");
        RosterSpeedProfile unknown = loco("NoMomentum", -1).getSpeedProfile();
        assertEquals(0.2f, unknown.getDecoderSettingAfter(t, 0.5f, 0.2f, 0.01f), 0.0f, "momentum not known: at once");
        assertEquals(0.5f, unknown.getDecoderSettingAfter(t, 0.2f, 0.5f, 0.01f), 0.0f, "momentum not known: at once");
    }

    /**
     * Where the braking test has measured the loco's deceleration, a decoder
     * sent a lower speed slows at that, not by its CV4.
     */
    @Test
    public void testDecoderSettingAfterByMeasuredBraking() throws IOException {
        RosterEntry re = loco("Momentum", 4);
        RosterSpeedProfile sp = re.getSpeedProfile();
        sp.setBrakingDeceleration(true, 60.0f); // mm/s/s: 0.2 of the setting a second
        DccThrottle t = throttleAtHalf();
        assertEquals(0.4f, sp.getDecoderSettingAfter(t, 0.5f, 0.2f, 0.5f), 0.006f, "30 mm/s slower after half a second");
        assertEquals(0.2f, sp.getDecoderSettingAfter(t, 0.5f, 0.2f, 1.6f), 0.0f, "no lower than it is sent");
    }

    /**
     * The roster entry's file is read again when it has changed, not each
     * time its decoder's momentum is asked for.
     */
    @Test
    public void testDecoderMomentumIsReadAgainWhenTheFileChanges() throws IOException {
        RosterEntry re = loco("Momentum", 4);
        RosterSpeedProfile sp = re.getSpeedProfile();
        DccThrottle t = throttleAtHalf();
        float cv4of4 = sp.getDecoderSlowingDistance(t, 150.0f, 60.0f);
        File file = new File(Roster.getDefault().getRosterFilesLocation(), "Momentum.xml");
        Files.write(file.toPath(), new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)
                .replace("name=\"4\" value=\"4\"", "name=\"4\" value=\"12\"").getBytes(StandardCharsets.UTF_8));
        assertEquals(3.0f * cv4of4, sp.getDecoderSlowingDistance(t, 150.0f, 60.0f), 0.03f * cv4of4,
                "with CV4 12 in the file it takes three times as far");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(folder));
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initDebugThrottleManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
