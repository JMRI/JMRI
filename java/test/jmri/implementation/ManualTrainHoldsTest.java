package jmri.implementation;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;

import jmri.*;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.trainrecord.TrainPositionEstimator;
import jmri.jmrix.ThrottleSpeedLimits;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link ManualTrainHolds}.
 * <p>
 * Blocks A - B - C - D in a line, C reached from B through turnout IT1 set
 * closed. A manual train with loco 3 is in B and A, front towards C.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class ManualTrainHoldsTest {

    private final DccLocoAddress loco = new DccLocoAddress(3, false);
    private Block a;
    private Block b;
    private Block c;
    private Block d;
    private Turnout t;
    private TrainRecord record;
    private ManualTrainHolds holds;
    private BlockHolders holders;
    private DebugThrottle throttle;

    @Test
    public void testHoldsItsBlockAndTheBlockAhead() {
        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b, c)), "holds B and C: " + holds.getHeld(record));
        assertNull(holds.getRefusal(record));
        List<BlockHolders.Holding> h = holders.getHoldings(c);
        assertEquals(1, h.size());
        assertSame(record, h.get(0).getHolder());
        assertEquals(BlockHolders.Kind.MANUAL_TRAIN, h.get(0).getKind());
        assertTrue(holders.getHoldings(d).isEmpty(), "only one Block ahead");

        JUnitUtil.setBeanStateAndWait(t, Turnout.THROWN);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b)), "C let go of once the way there is not set");
    }

    @Test
    public void testMovingOnLetsGoBehindAndTakesTheNext() {
        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b, c)), "holds A, B and C");
        ThreadingUtil.runOnLayout(() -> record.place(List.of(c, b), true)); // moved on into C
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(b, c, d)), "holds D, the Block ahead now: "
                + holds.getHeld(record));
        assertTrue(holders.getHoldings(a).stream().noneMatch(h -> h.getHolder() == record), "A let go of");
        assertSame(record, holders.getHoldings(d).get(0).getHolder());
    }

    @Test
    public void testRefusedTrackHeldByAnotherAndStopped() {
        // Dispatcher holds C
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section C");
        s.addBlock(c);
        s.setState(Section.FORWARD);

        throttle.setSpeedSetting(0.6f);
        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getRefusal(record) != null, "refused C");
        assertTrue(holds.getRefusal(record).contains("C"), holds.getRefusal(record));
        assertEquals(Set.of(a, b), holds.getHeld(record), "holds only the Blocks it is in");
        assertEquals(0.0f, throttle.getSpeedSetting(), 0.0001f, "its loco is stopped");
        assertEquals(holds.getRefusal(record), InstanceManager.getDefault(ThrottleSpeedLimits.class).getReason(loco));

        throttle.setSpeedSetting(0.8f);
        assertEquals(0.0f, throttle.getSpeedSetting(), 0.0001f, "and can't be driven on");

        s.setState(Section.FREE); // Dispatcher lets go of C
        JUnitUtil.waitFor(() -> holds.getRefusal(record) == null, "C granted once let go of");
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b, c)), "holds C");
        JUnitUtil.waitFor(() -> Math.abs(throttle.getSpeedSetting() - 0.8f) < 0.0001f,
                "its loco goes on at the speed asked for");
    }

    @Test
    public void testTwoManualTrainsFirstToAskHasIt() {
        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getHeld(record).contains(c), "the first train holds C");
        // another manual train in D, front towards C
        TrainRecord other = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Down Goods");
        ThreadingUtil.runOnLayout(() -> other.place(List.of(d), true));
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) other).commanded(new TrainRecord.SpeedCommand(
                new DccLocoAddress(4, false), 0.0f, true, false, System.nanoTime(), java.time.Instant.now())));
        JUnitUtil.waitFor(() -> holds.getRefusal(other) != null, "the second is refused C");
        assertEquals(Set.of(d), holds.getHeld(other));
    }

    @Test
    public void testDispatchersOwnTrainIsNotHeldHere() {
        ThreadingUtil.runOnLayout(() -> record.setReservedBlocks(Set.of(a, b, c), true));
        holds.setActive(true);
        holds.update();
        assertTrue(holds.getHeld(record).isEmpty(), "kept to its reserved Blocks: Dispatcher runs it");
        assertNull(holds.getRefusal(record));
    }

    @Test
    public void testTrackReservedForTheSameTrainInManualModeIsItsOwn() {
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section C");
        s.addBlock(c);
        s.setState(Section.FORWARD);
        ThreadingUtil.runOnLayout(() -> record.setReservedBlocks(Set.of(a, b, c), false)); // manual mode
        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b, c)), "C is its own");
        assertNull(holds.getRefusal(record));
    }

    @Test
    public void testTurnedOffLetsGoAndLiftsTheLimit() {
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section C");
        s.addBlock(c);
        s.setState(Section.FORWARD);
        throttle.setSpeedSetting(0.5f);
        holds.setActive(true);
        JUnitUtil.waitFor(() -> throttle.getSpeedSetting() == 0.0f, "stopped");
        holds.setActive(false);
        assertTrue(holds.getHeld(record).isEmpty());
        assertTrue(holders.getHoldings(b).stream().noneMatch(h -> h.getHolder() == record));
        // a lifted limit takes it back up in steps
        JUnitUtil.waitFor(() -> Math.abs(throttle.getSpeedSetting() - 0.5f) < 0.0001f, "the limit is lifted");
    }

    /**
     * A train detected only at its head, 600 mm long, has run through E and
     * F, each 500 mm, into G. Its stock may still be in F and in E, though
     * they read empty, so it holds them too, with G and, ahead, H.
     */
    @Test
    public void testHoldsWhereItsUnseenStockMayStillBe() {
        Block e = detected("E");
        Block f = detected("F");
        Block g = detected("G");
        Block h = detected("H");
        Block[] line = {e, f, g, h};
        for (int i = 1; i < line.length; i++) {
            line[i - 1].addPath(new Path(line[i], 0, 0));
            line[i].addPath(new Path(line[i - 1], 0, 0));
        }
        set(e, Sensor.ACTIVE);
        TrainRecord headOnly = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Goods");
            r.setDetection(TrainRecord.Detection.HEAD_ONLY);
            r.setLength(TrainRecord.LengthSource.ENTERED, 600.0);
            r.place(List.of(e), true);
            return r;
        });
        set(f, Sensor.ACTIVE);
        set(e, Sensor.INACTIVE);
        set(g, Sensor.ACTIVE);
        set(f, Sensor.INACTIVE);
        assertEquals(List.of(g), headOnly.getBlocks(), "the record has its head in G only");

        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getHeld(headOnly).equals(Set.of(g, f, e, h)),
                "holds G, F and E behind it, and H ahead: " + holds.getHeld(headOnly));
        assertNull(holds.getRefusal(headOnly));
        assertSame(headOnly, holders.getHoldings(f).get(0).getHolder(), "F, which reads empty, is held for it");
        assertEquals(BlockHolders.Kind.MANUAL_TRAIN, holders.getHoldings(f).get(0).getKind());

        // 400 mm long, its stock can't reach back into E
        ThreadingUtil.runOnLayout(() -> headOnly.setLength(TrainRecord.LengthSource.ENTERED, 400.0));
        JUnitUtil.waitFor(() -> holds.getHeld(headOnly).equals(Set.of(g, f, h)), "E let go of: " + holds.getHeld(headOnly));
    }

    private long nanos = 1_000_000_000L;

    private Block detected(String name) {
        Block block = InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + name);
        block.setUserName(name);
        block.setLength(500.0f);
        Sensor s = InstanceManager.getDefault(SensorManager.class).provideSensor("IS" + name);
        block.setSensor(s.getSystemName());
        set(block, Sensor.INACTIVE);
        return block;
    }

    private void set(Block block, int state) {
        nanos += 1_000_000_000L;
        long at = nanos;
        Sensor s = java.util.Objects.requireNonNull(block.getSensor());
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) s).setOwnState(state, at));
    }

    @Test
    public void testThePreferenceTurnsItOn() {
        TrainTrackingPreferences prefs = new TrainTrackingPreferences();
        assertFalse(prefs.isManualTrainsHoldTrack(), "off by default");
        prefs.setManualTrainsHoldTrack(true);
        assertTrue(holds.isActive());
        prefs.setManualTrainsHoldTrack(false);
        assertFalse(holds.isActive());
    }

    /**
     * A loco that runs at 500 mm/s at full speed forward and 400 in reverse,
     * its speed in step with its setting, whose decoder takes 2 seconds over
     * the whole range. Told to stop at a setting s, forward, it runs on for
     * 0.3 seconds at 500s mm/s, then slows for 2s seconds at 250s mm/s on
     * average: 150s + 500s&sup2; mm.
     */
    @Test
    public void testHowFarItRunsOnAndTheSpeedItCanStopFrom() {
        RosterSpeedProfile profile = new RosterSpeedProfile(new RosterEntry("Linear"));
        for (int i = 1; i <= 10; i++) {
            profile.setSpeed(i * 100, i * 50.0f, i * 40.0f);
        }
        TrainPositionEstimator.Momentum twoSeconds = new TrainPositionEstimator.Momentum(0, 2);
        ManualTrainHolds.Braking forward = new ManualTrainHolds.Braking(profile, true, 1.0, twoSeconds);
        assertEquals(650.0, forward.from(1.0), 3.0);
        assertEquals(440.0, forward.from(0.8), 3.0);
        assertEquals(200.0, forward.from(0.5), 2.0);
        assertEquals(0.0, forward.from(0.0), 0.0);
        assertEquals(0.5, forward.setting(250.0), 0.002);
        assertEquals(0.0, forward.setting(0.0), 0.0);
        assertEquals(1.0, forward.setting(900.0), 0.0, "faster than it goes");

        assertEquals(1.0f, forward.settingToStopWithin(660.0), 0.0f, "room to stop from full speed");
        float from440 = forward.settingToStopWithin(440.0);
        assertTrue(from440 >= 0.78f && from440 <= 0.80f, "about 0.8, never over: " + from440);
        assertEquals(0.0f, forward.settingToStopWithin(0.0), 0.0f);
        assertEquals(0.0f, forward.settingToStopWithin(-25.0), 0.0f);
        for (double room = 10.0; room < 650.0; room += 10.0) {
            float setting = forward.settingToStopWithin(room);
            assertTrue(forward.from(setting) <= room, "stops within " + room + " from " + setting);
            assertTrue(forward.from(setting + 0.011f) > room, "and from no more: " + room + " from " + setting);
        }

        // slower in reverse, so it stops in less: 120s + 400s squared
        assertEquals(520.0, new ManualTrainHolds.Braking(profile, false, 1.0, twoSeconds).from(1.0), 3.0);
        // measured to run a tenth slower than its profile
        assertEquals(585.0, new ManualTrainHolds.Braking(profile, true, 0.9, twoSeconds).from(1.0), 3.0);
        // no momentum: only the time it takes to be told
        assertEquals(150.0, new ManualTrainHolds.Braking(profile, true, 1.0,
                TrainPositionEstimator.Momentum.NONE).from(1.0), 0.5);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initSectionManager();
        InternalSystemConnectionMemo memo = InstanceManager.getDefault(InternalSystemConnectionMemo.class);
        JUnitUtil.initDebugThrottleManager(memo);
        throttle = new DebugThrottle(loco, memo);
        a = new Block("IB1", "A");
        b = new Block("IB2", "B");
        c = new Block("IB3", "C");
        d = new Block("IB4", "D");
        t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        JUnitUtil.setBeanStateAndWait(t, Turnout.CLOSED);
        b.addPath(new Path(a, Path.WEST, Path.EAST));
        b.addPath(new Path(c, Path.EAST, Path.WEST, new BeanSetting(t, Turnout.CLOSED)));
        c.addPath(new Path(b, Path.WEST, Path.EAST, new BeanSetting(t, Turnout.CLOSED)));
        c.addPath(new Path(d, Path.EAST, Path.WEST));
        d.addPath(new Path(c, Path.WEST, Path.EAST));
        RosterEntry entry = new RosterEntry("Up Freight");
        entry.setDccAddress("3");
        entry.setLongAddress(false);
        record = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Up Freight");
        ThreadingUtil.runOnLayout(() -> {
            record.setRosterEntries(List.of(entry));
            record.place(List.of(b, a), true);
        });
        holds = InstanceManager.getDefault(ManualTrainHolds.class);
        holders = InstanceManager.getDefault(BlockHolders.class);
    }

    @AfterEach
    public void tearDown() {
        holds.setActive(false);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

}
