package jmri.jmrit.roster;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import jmri.DccLocoAddress;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.Throttle;
import jmri.jmrit.roster.RosterSpeedProfile.SpeedSetting;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.FileUtil;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Slowing over a distance allows for the decoder's momentum. Each plan is
 * followed through here as a decoder with momentum would follow it, by a
 * model written for the test: its setting falls towards each setting it is
 * sent at the rate its CV4 gives.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class RosterSpeedProfileMomentumTest {

    /** Full speed, mm/s: the profile is 300 mm/s at full setting, in proportion below. */
    private static final float FULL = 300.0f;

    /**
     * A roster entry whose file has a CV4, with a speed profile.
     *
     * @param cv4 the CV4 value, or -1 for a roster entry with no file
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

    /**
     * Plan a stop over a distance from half speed, 150 mm/s.
     *
     * @return the commands planned
     */
    private static List<SpeedSetting> planStop(RosterEntry re, DccThrottle t, float mm, boolean asBefore) {
        RosterSpeedProfile sp = re.getSpeedProfile();
        sp.setTestMode(true);
        sp.setMinMaxLimits(0.0f, 1.0f);
        sp.planStopToZeroOverDistance(t, mm, 1.0f, asBefore);
        List<SpeedSetting> plan = new ArrayList<>(sp.getSpeedStepTrace());
        sp.cancelSpeedChange();
        return plan;
    }

    /**
     * Stop over a distance from half speed by speed steps, as Dispatcher's
     * Stop by Speed Profile does where the Section has no stop distance.
     *
     * @return the commands planned
     */
    private static List<SpeedSetting> stopBySteps(RosterEntry re, DccThrottle t, float mm) {
        RosterSpeedProfile sp = re.getSpeedProfile();
        sp.setTestMode(true);
        sp.setMinMaxLimits(0.0f, 1.0f);
        sp.changeLocoSpeed(t, mm, 0.0f);
        List<SpeedSetting> plan = new ArrayList<>(sp.getSpeedStepTrace());
        sp.cancelSpeedChange();
        return plan;
    }

    /**
     * How far a loco runs before it is at the speed of a plan's last command,
     * sent the plan's commands from half setting, its decoder taking a time to bring its setting down from
     * full to nothing.
     *
     * @param decelerationSeconds that time; 0 for a decoder with no momentum
     */
    private static double runs(List<SpeedSetting> plan, double decelerationSeconds) {
        double setting = 0.5;
        double mm = 0;
        double ms = 0.25; // a quarter of a millisecond at a time
        // every command but the last for its time; the last is the speed it ends at
        for (SpeedSetting command : plan.subList(0, plan.size() - 1)) {
            for (double t = 0; t < command.getDuration(); t += ms) {
                setting = fall(setting, command.getSpeedStep(), decelerationSeconds, ms);
                mm += setting * FULL * ms / 1000;
            }
        }
        float last = plan.get(plan.size() - 1).getSpeedStep();
        while (setting > last) {
            setting = fall(setting, last, decelerationSeconds, ms);
            mm += setting * FULL * ms / 1000;
        }
        return mm;
    }

    private static double fall(double setting, double sent, double decelerationSeconds, double ms) {
        if (decelerationSeconds <= 0 || setting <= sent) {
            return sent;
        }
        return Math.max(sent, setting - ms / 1000 / decelerationSeconds);
    }

    @Test
    public void testAStopAllowsForTheDecodersMomentum() throws IOException {
        DccThrottle t = throttleAtHalf();
        List<SpeedSetting> none = planStop(loco("none", -1), t, 600.0f, false);
        assertEquals(600, runs(none, 0), 8, "with no momentum, the loco stops at the distance");
        double late = runs(none, 10 * 0.896);
        assertTrue(late > 615, "a decoder with CV4 10 sent the same commands runs on past it: " + late);

        t.setSpeedSetting(0.5f);
        List<SpeedSetting> allowed = planStop(loco("ten", 10), t, 600.0f, false);
        assertEquals(600, runs(allowed, 10 * 0.896), 8, "planned for its CV4 10, it stops at the distance");
    }

    @Test
    public void testNoAllowanceAsInEarlierVersions() throws IOException {
        DccThrottle t = throttleAtHalf();
        List<SpeedSetting> none = planStop(loco("none", -1), t, 600.0f, true);
        t.setSpeedSetting(0.5f);
        List<SpeedSetting> asBefore = planStop(loco("ten", 10), t, 600.0f, true);
        assertEquals(describe(none), describe(asBefore), "planned as in earlier versions: no allowance");
    }

    @Test
    public void testNoAllowanceWithMomentumTurnedOff() throws IOException {
        DccThrottle t = throttleAtHalf();
        List<SpeedSetting> none = planStop(loco("none", -1), t, 600.0f, false);
        RosterEntry re = loco("ten", 10);
        re.setFunctionRoles(5, EnumSet.of(FunctionRole.MOMENTUM_OFF));
        t.setSpeedSetting(0.5f);
        t.setFunction(5, true);
        assertEquals(describe(none), describe(planStop(re, t, 600.0f, false)),
                "F5, which turns the decoder's momentum off, is on: its CV4 isn't in force");
        t.setFunction(5, false);
        t.setSpeedSetting(0.5f);
        assertEquals(600, runs(planStop(re, t, 600.0f, false), 10 * 0.896), 8, "F5 off: allowed for");
    }

    @Test
    public void testADecoderThatCantStopInTheDistanceIsStoppedAtOnce() throws IOException {
        DccThrottle t = throttleAtHalf();
        // CV4 40: 17.9 s from half speed, 150 mm/s, to a stand: 1344 mm
        List<SpeedSetting> plan = planStop(loco("forty", 40), t, 600.0f, false);
        assertEquals(1, plan.size(), "one command: " + describe(plan));
        assertEquals(0.0f, plan.get(0).getSpeedStep(), "to stop");
        JUnitAppender.assertWarnMessageStartsWith("forty can't slow from 150 mm/s within 600 mm: "
                + "its decoder's momentum takes it 13");
    }

    @Test
    public void testHowLongAPlanTakesWithTheDecoder() throws IOException {
        DccThrottle t = throttleAtHalf();
        RosterEntry forty = loco("forty", 40);
        planStop(forty, t, 600.0f, false);
        JUnitAppender.assertWarnMessageStartsWith("forty can't slow from 150 mm/s within 600 mm: ");
        assertEquals(17.92f, forty.getSpeedProfile().getPlanSecondsWithDecoder(), 0.1f,
                "told to stop at once, its CV4 40 takes 17.9 s from half speed to a stand");

        t.setSpeedSetting(0.5f);
        RosterEntry ten = loco("ten", 10);
        List<SpeedSetting> allowed = planStop(ten, t, 600.0f, false);
        float commands = 0.0f;
        for (SpeedSetting step : allowed.subList(0, allowed.size() - 1)) {
            commands += step.getDuration() / 1000.0f;
        }
        assertTrue(ten.getSpeedProfile().getPlanSecondsWithDecoder() >= commands,
                "no less than its commands up to the last take, " + commands + " s: "
                        + ten.getSpeedProfile().getPlanSecondsWithDecoder());

        t.setSpeedSetting(0.5f);
        planStop(ten, t, 600.0f, true);
        assertEquals(0.0f, ten.getSpeedProfile().getPlanSecondsWithDecoder(), "planned as in earlier versions");

        t.setSpeedSetting(0.5f);
        RosterEntry none = loco("none", -1);
        planStop(none, t, 600.0f, false);
        assertEquals(0.0f, none.getSpeedProfile().getPlanSecondsWithDecoder(), "no momentum known");

        // and a stop by speed steps, as Dispatcher's Stop by Speed Profile makes
        t.setSpeedSetting(0.5f);
        stopBySteps(forty, t, 600.0f);
        JUnitAppender.assertWarnMessageStartsWith("forty can't slow from 150 mm/s within 600 mm: ");
        assertEquals(17.92f, forty.getSpeedProfile().getPlanSecondsWithDecoder(), 0.1f, "by speed steps, at once");
        t.setSpeedSetting(0.5f);
        stopBySteps(none, t, 600.0f);
        assertEquals(0.0f, none.getSpeedProfile().getPlanSecondsWithDecoder(), "by speed steps, no momentum known");
    }

    @Test
    public void testTheBrakingTestsFigureIsUsedBeforeCv4() throws IOException {
        DccThrottle t = throttleAtHalf();
        RosterEntry re = loco("measured", 40);
        // measured: 60 mm/s/s, which is 5 s from full speed, where its CV4 would say 35.8 s
        re.getSpeedProfile().setBrakingDeceleration(true, 60.0f);
        List<SpeedSetting> plan = planStop(re, t, 600.0f, false);
        assertEquals(600, runs(plan, FULL / 60.0), 8, "planned for the measured braking, it stops at the distance");
    }

    @Test
    public void testAnApproachToMinimumSpeedAllowsForMomentum() throws IOException {
        DccThrottle t = throttleAtHalf();
        RosterEntry re = loco("ten", 10);
        RosterSpeedProfile sp = re.getSpeedProfile();
        sp.setTestMode(true);
        sp.setMinMaxLimits(0.1f, 1.0f);
        sp.planApproachToMinOverDistance(t, 600.0f, 1.0f, false);
        List<SpeedSetting> plan = new ArrayList<>(sp.getSpeedStepTrace());
        sp.cancelSpeedChange();
        assertEquals(0.1f, plan.get(plan.size() - 1).getSpeedStep(), 0.01f, "ends at its minimum speed");
        double reached = runs(plan, 10 * 0.896);
        assertTrue(reached <= 601 && reached > 560, "and is at it by the distance, not after: " + reached);
    }

    @Test
    public void testAStopBySpeedStepsAllowsForTheDecodersMomentum() throws IOException {
        DccThrottle t = throttleAtHalf();
        List<SpeedSetting> none = stopBySteps(loco("none", -1), t, 600.0f);
        assertEquals(600, runs(none, 0), 8, "with no momentum, the loco stops at the distance: " + describe(none));
        double late = runs(none, 10 * 0.896);
        assertTrue(late > 615, "a decoder with CV4 10 sent the same steps runs on past it: " + late);

        t.setSpeedSetting(0.5f);
        List<SpeedSetting> allowed = stopBySteps(loco("ten", 10), t, 600.0f);
        double stops = runs(allowed, 10 * 0.896);
        assertTrue(stops <= 601 && stops > 570, "planned for its CV4 10, it stops by the distance: " + stops
                + " with " + describe(allowed));
    }

    @Test
    public void testAStopBySpeedStepsWithMomentumTurnedOff() throws IOException {
        DccThrottle t = throttleAtHalf();
        List<SpeedSetting> none = stopBySteps(loco("none", -1), t, 600.0f);
        RosterEntry re = loco("ten", 10);
        re.setFunctionRoles(5, EnumSet.of(FunctionRole.MOMENTUM_OFF));
        t.setSpeedSetting(0.5f);
        t.setFunction(5, true);
        assertEquals(describe(none), describe(stopBySteps(re, t, 600.0f)),
                "F5, which turns the decoder's momentum off, is on: the same steps");
    }

    @Test
    public void testAStopBySpeedStepsTheDecoderCantMakeIsSentAtOnce() throws IOException {
        DccThrottle t = throttleAtHalf();
        List<SpeedSetting> plan = stopBySteps(loco("forty", 40), t, 600.0f);
        assertEquals(0.0f, plan.get(0).getSpeedStep(), "to stop, first: " + describe(plan));
        JUnitAppender.assertWarnMessageStartsWith("forty can't slow from 150 mm/s within 600 mm: "
                + "its decoder's momentum takes it 13");
    }

    @Test
    public void testSlowingBySpeedStepsToALowerSpeedAllowsForMomentum() throws IOException {
        DccThrottle t = throttleAtHalf();
        RosterSpeedProfile sp = loco("ten", 10).getSpeedProfile();
        sp.setTestMode(true);
        sp.setMinMaxLimits(0.0f, 1.0f);
        sp.changeLocoSpeed(t, 600.0f, 0.2f);
        List<SpeedSetting> plan = new ArrayList<>(sp.getSpeedStepTrace());
        sp.cancelSpeedChange();
        assertEquals(0.2f, plan.get(plan.size() - 1).getSpeedStep(), 0.01f, "ends at 20%: " + describe(plan));
        double reached = runs(plan, 10 * 0.896);
        assertTrue(reached <= 601 && reached > 540, "and is at it by the distance, not after: " + reached);
    }

    @Test
    public void testDecelerationSecondsFromTheRosterFile() throws IOException {
        assertEquals(8.96f, DecoderMomentumUnits.decelerationSeconds(loco("ten", 10)), 0.001f, "CV4 10, NMRA");
        RosterEntry esu = loco("esu", 10);
        esu.setDecoderFamily("ESU LokSound 5");
        esu.setDecoderModel("LokSound 5");
        assertEquals(2.5f, DecoderMomentumUnits.decelerationSeconds(esu), 0.001f, "CV4 10, in ESU's units");
        assertEquals(0.0f, DecoderMomentumUnits.decelerationSeconds(loco("none", -1)), "no file");
        assertEquals(0.0f, DecoderMomentumUnits.decelerationSeconds(new RosterEntry("missing.xml")), "no such file");
        assertEquals(0.0f, DecoderMomentumUnits.decelerationSeconds(null), "no roster entry");
    }

    /**
     * On a busy computer planning takes time, and the loco runs on meanwhile:
     * the first step is cut short by as much.
     */
    @Test
    public void testPlanningTakesTime() {
        RosterEntry re = new RosterEntry();
        re.setId("Busy");
        AtomicBoolean busy = new AtomicBoolean(true);
        RosterSpeedProfile sp = new RosterSpeedProfile(re) {
            @Override
            public float getSpeed(float speedStep, boolean isForward) {
                if (busy.getAndSet(false)) {
                    LockSupport.parkNanos(450_000_000L);
                }
                return super.getSpeed(speedStep, isForward);
            }
        };
        for (int i = 1; i <= 10; i++) {
            sp.setSpeed(i * 100, i * FULL / 10, i * FULL / 10);
        }
        re.setSpeedProfile(sp);
        DccThrottle t = throttleAtHalf();
        List<Long> sent = new CopyOnWriteArrayList<>();
        t.addPropertyChangeListener(Throttle.SPEEDSETTING, e -> sent.add(System.nanoTime()));
        sp.setMinMaxLimits(0.0f, 1.0f);
        ThreadingUtil.runOnGUI(() -> sp.planStopToZeroOverDistance(t, 300.0f));
        JUnitUtil.waitFor(() -> sent.size() >= 2, "two commands sent");
        ThreadingUtil.runOnGUI(sp::cancelSpeedChange);
        long firstMs = (sent.get(1) - sent.get(0)) / 1_000_000L;
        assertTrue(firstMs < 400, "first step of 500 ms, planned 450 ms late, held for " + firstMs + " ms");
    }

    private static String describe(List<SpeedSetting> plan) {
        StringBuilder s = new StringBuilder();
        for (SpeedSetting c : plan) {
            s.append(c.getSpeedStep()).append(" for ").append(c.getDuration()).append("; ");
        }
        return s.toString();
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initDebugThrottleManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
