package jmri.implementation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Objects;

import jmri.Block;
import jmri.BlockManager;
import jmri.DccLocoAddress;
import jmri.IdTag;
import jmri.IdTagManager;
import jmri.InstanceManager;
import jmri.Path;
import jmri.RailCom;
import jmri.Reporter;
import jmri.ReporterManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecord.End;
import jmri.TrainRecord.Reason.Rule;
import jmri.TrainRecordManager;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrix.loconet.TranspondingTag;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Trains are where Reporters report them, if that is chosen: on Blocks with
 * and without detectors, joined in a line.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainRecordReportersTest {

    private TrainRecordManager manager;
    private Block a;
    private Block b;
    private Block c;
    private Block d;
    private TrainRecord train;
    private IdTag tag;

    private static Block block(String name) {
        Block block = InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + name);
        block.setUserName(name);
        block.setReporter(InstanceManager.getDefault(ReporterManager.class).provideReporter("IR" + name));
        return block;
    }

    private static void join(Block one, Block other) {
        one.addPath(new Path(other, 0, 0));
        other.addPath(new Path(one, 0, 0));
    }

    /** Give a Block a detector. */
    private static void detect(Block block, int state) {
        Sensor s = InstanceManager.getDefault(SensorManager.class).provideSensor("IS" + block.getUserName());
        sense(s, state, 60); // a minute ago
        block.setSensor(s.getSystemName());
    }

    private static void sense(Sensor s, int state, long secondsAgo) {
        long nanos = System.nanoTime() - secondsAgo * 1_000_000_000L;
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) s).setOwnState(state, nanos));
        settle();
    }

    private static void show(Block block, int state) {
        sense(Objects.requireNonNull(block.getSensor()), state, 0);
    }

    /** What is queued on the layout thread (Swing thread) is done. */
    private static void settle() {
        for (int i = 0; i < 3; i++) {
            ThreadingUtil.runOnGUI(() -> {
            });
        }
    }

    private static void report(Block block, Object report) {
        report(Objects.requireNonNull(block.getReporter()), report);
    }

    private static void report(Reporter reporter, Object report) {
        ThreadingUtil.runOnLayout(() -> {
            reporter.setReport(null);
            reporter.setReport(report);
        });
        settle();
    }

    private static IdTag tag(String id) {
        return InstanceManager.getDefault(IdTagManager.class).provideIdTag(id);
    }

    private void use(boolean reporters) {
        ThreadingUtil.runOnLayout(() -> manager.setReportersUsed(reporters));
    }

    private void place(TrainRecord r, Block... in) {
        ThreadingUtil.runOnLayout(() -> r.place(List.of(in), false));
    }

    private static Rule lastRule(TrainRecord r) {
        return r.getHistory().get(0).getRule();
    }

    // what a Reporter's report does unless reports are chosen, by way of the Block's value
    @Test
    public void testNotChosen() {
        assertFalse(manager.isReportersUsed(), "off unless chosen");
        report(a, tag);
        assertEquals(tag, a.getValue());
        assertFalse(train.isPlaced(), "nothing from a Block with no detector");
        detect(b, Sensor.ACTIVE);
        report(b, tag);
        assertEquals(List.of(b), train.getBlocks(), "placed where a Block shows occupied");
        assertEquals(Rule.PLACED_BY_VALUE, lastRule(train));
        report(a, tag);
        assertEquals(List.of(b), train.getBlocks(), "and not moved by a report");
        report(b, tag("FFFF"));
        assertNotNull(manager.getByName("IDFFFF"), "any tag there makes a train");
    }

    @Test
    public void testFromReporterToReporterWithNoDetectors() {
        use(true);
        report(a, tag);
        assertEquals(List.of(a), train.getBlocks());
        assertEquals(Confidence.CONFIRMED, train.getConfidence());
        assertEquals(Rule.READ_BY_REPORTER, lastRule(train));
        assertFalse(train.isIdentifiedByValue());
        long before = System.nanoTime();
        report(b, tag);
        assertEquals(List.of(b), train.getBlocks(), "in the next, and gone from the last");
        assertEquals(End.FRONT, train.getLeadingEnd());
        List<TrainRecord.TrailEntry> trail = train.getTrail();
        assertEquals(a, trail.get(trail.size() - 1).getFrom());
        assertTrue(trail.get(trail.size() - 1).getTimeNanos() >= before);
        report(d, tag);
        assertEquals(List.of(d), train.getBlocks(), "missed in C, which it came through");
        assertEquals(End.FRONT, train.getLeadingEnd());
        assertEquals(List.of(c), Objects.requireNonNull(train.getReason(d)).getThrough());
        Block far = block("Far");
        report(far, tag);
        assertEquals(List.of(far), train.getBlocks(), "carried there, by no path JMRI knows");
        assertEquals(Confidence.CONFIRMED, train.getConfidence());
        int history = train.getHistory().size();
        report(far, tag);
        report(far, tag);
        assertEquals(history, train.getHistory().size(), "nothing new");
    }

    @Test
    public void testRoundALoop() {
        join(d, a);
        use(true);
        for (int lap = 0; lap < 3; lap++) {
            for (Block block : List.of(a, b, c, d)) {
                report(block, tag);
                assertEquals(List.of(block), train.getBlocks(), "lap " + lap);
            }
        }
        assertEquals(End.FRONT, train.getLeadingEnd(), "the same way all along");
    }

    // a reader can send a report late, or twice
    @Test
    public void testLateReport() {
        use(true);
        report(a, tag);
        report(b, tag);
        report(a, tag);
        assertEquals(List.of(b), train.getBlocks(), "it had only just come from A");
        JUnitUtil.waitFor((int) (TrainRecordWatcher.LATE_REPORT_SECONDS * 1000) + 200);
        report(a, tag);
        assertEquals(List.of(a), train.getBlocks(), "later, it has gone back");
    }

    @Test
    public void testNotMovedFromWhereADetectorShowsIt() {
        use(true);
        detect(a, Sensor.ACTIVE);
        place(train, a);
        report(d, tag); // C and B between have no detector: it can't have left A
        assertEquals(List.of(d, c, b, a), train.getBlocks(), "it reaches from D back to A");
        place(train, a);
        Block far = block("Far");
        report(far, tag);
        report(far, tag);
        assertEquals(List.of(a), train.getBlocks(), "left where it is seen");
        assertEquals(Confidence.CONFIRMED, train.getConfidence());
        assertEquals(Rule.READ_NOT_BELIEVED, lastRule(train));
        assertEquals(1, train.getHistory().stream().filter(r -> r.getRule() == Rule.READ_NOT_BELIEVED).count());
        assertEquals("Express", manager.getHistory(far).get(0).getTrain(), "the Block's history says so");
        ThreadingUtil.runOnLayout(() -> manager.setUntrusted(a, true));
        report(far, tag);
        assertEquals(List.of(far), train.getBlocks(), "a detector that isn't trusted shows nothing");
    }

    @Test
    public void testReportBeforeTheDetector() {
        use(true);
        detect(b, Sensor.INACTIVE);
        report(b, tag);
        assertFalse(train.isPlaced(), "B still shows empty");
        show(b, Sensor.ACTIVE);
        assertEquals(List.of(b), train.getBlocks(), "it is there now");
    }

    @Test
    public void testReportAfterTheTrainHasGone() {
        use(true);
        detect(a, Sensor.ACTIVE);
        detect(b, Sensor.INACTIVE);
        TrainRecord other = manager.newRecord("Other");
        place(other, a);
        show(a, Sensor.INACTIVE);
        report(a, tag);
        show(a, Sensor.ACTIVE);
        assertFalse(train.isPlaced(), "not taken for what comes next into A");
    }

    @Test
    public void testSettlesWhichTrainEntered() {
        use(true);
        for (Block block : List.of(a, b, c)) {
            detect(block, block == b ? Sensor.INACTIVE : Sensor.ACTIVE);
        }
        TrainRecord other = manager.newRecord("Other");
        place(train, a);
        place(other, c);
        show(b, Sensor.ACTIVE);
        assertEquals(Confidence.AMBIGUOUS, train.getConfidence());
        assertEquals(Confidence.AMBIGUOUS, other.getConfidence());
        // from its RailCom address: its tag is not one the train's record has
        RailCom railCom = new DefaultRailCom("ID3", null);
        railCom.setDccAddress(new DccLocoAddress(3, false));
        report(b, railCom);
        assertEquals(List.of(b, a), train.getBlocks());
        assertEquals(Confidence.CONFIRMED, train.getConfidence());
        assertEquals(Confidence.CONFIRMED, other.getConfidence());
        assertEquals(List.of(c), other.getBlocks());
    }

    @Test
    public void testReportSettledBeforeIsPutRight() {
        // the train not known to move was taken to have entered B; the report says which it was
        use(true);
        detect(b, Sensor.INACTIVE);
        detect(c, Sensor.ACTIVE);
        TrainRecord other = manager.newRecord("Other");
        place(other, c);
        show(b, Sensor.ACTIVE);
        assertEquals(List.of(b, c), other.getBlocks());
        report(b, tag);
        assertEquals(List.of(b), train.getBlocks());
        assertEquals(List.of(c), other.getBlocks(), "it hadn't moved");
    }

    @Test
    public void testFoundAgain() {
        use(true);
        detect(b, Sensor.ACTIVE);
        place(train, b);
        ThreadingUtil.runOnLayout(() -> manager.reportOverdue(train, b, true));
        assertEquals(Confidence.STALLED, train.getConfidence());
        report(b, tag);
        assertEquals(Confidence.CONFIRMED, train.getConfidence());
        assertEquals(Rule.READ_BY_REPORTER, lastRule(train));
        report(b, tag);
        assertEquals(1, train.getHistory().stream().filter(r -> r.getRule() == Rule.READ_BY_REPORTER).count());
    }

    @Test
    public void testWhatIsNoTrainDoesNothing() {
        use(true);
        detect(b, Sensor.ACTIVE);
        for (Block block : List.of(a, b)) {
            report(block, tag("BEEF"));
            report(block, "Coal");
            report(block, "");
            report(block, 7);
            IdTag wagon = tag("CAFE");
            wagon.setUserName("Coal wagon 7");
            report(block, wagon);
            report(block, new TranspondingTag("LD99"));
            report(block, new DefaultRailCom("IDX"));
        }
        assertEquals(1, manager.getRecords().size(), "no train made");
        assertFalse(train.isPlaced());
    }

    @Test
    public void testHowATrainIsNamed() {
        use(true);
        IdTag named = tag("1234567890");
        named.setUserName("Express");
        IdTag loco = tag("0987654321");
        loco.setUserName("Class 47");
        TranspondingTag transponding = new TranspondingTag("LD3");
        TranspondingTag lissy = new TranspondingTag("LD3:5");
        for (Object by : new Object[]{named, loco, "Express", "Class 47", transponding, lissy, "3", "3 enter",
            train.getFirstRosterEntry()}) {
            ThreadingUtil.runOnLayout(() -> train.unplace());
            report(a, by);
            assertEquals(List.of(a), train.getBlocks(), "by " + by);
        }
        ThreadingUtil.runOnLayout(() -> train.unplace());
        transponding.setProperty("entryexit", "exits");
        report(b, transponding);
        report(b, "3 exits");
        assertFalse(train.isPlaced(), "a loco leaving isn't there");
    }

    @Test
    public void testALocoWithNoTrainGetsOne() {
        use(true);
        RosterEntry entry = entry("Class 08", 8);
        Roster.getDefault().addEntry(entry);
        report(a, new TranspondingTag("LD8"));
        TrainRecord r = manager.getByRosterEntry(entry);
        assertNotNull(r);
        assertEquals("Class 08", Objects.requireNonNull(r).getName());
        assertEquals(List.of(a), r.getBlocks());
    }

    @Test
    public void testATrainWithSeveralTags() {
        use(true);
        IdTag van = tag("7777");
        ThreadingUtil.runOnLayout(() -> train.addIdTag(van));
        report(a, tag);
        report(b, tag);
        report(a, van);
        assertEquals(List.of(b, a), train.getBlocks(), "its rear is in A, soon after its front was");
        assertEquals(End.FRONT, train.getLeadingEnd(), "it still goes forward");
        report(c, tag);
        assertEquals(List.of(c, b), train.getBlocks(), "the van not yet in C");
        report(c, van);
        assertEquals(List.of(c), train.getBlocks());
        place(train, a);
    }

    @Test
    public void testValueGivenByAScript() {
        use(true);
        // a reader that is no Block's, whose reports a script gives to a Block
        Reporter free = InstanceManager.getDefault(ReporterManager.class).provideReporter("IRFree");
        tag.setWhereLastSeen(free);
        ThreadingUtil.runOnLayout(() -> {
            free.setReport(tag);
            a.setValue(tag);
        });
        settle();
        assertEquals(List.of(a), train.getBlocks());
        // and a value given with nothing reporting it
        ThreadingUtil.runOnLayout(() -> {
            free.setReport(null);
            c.setValue(tag);
        });
        settle();
        assertEquals(List.of(a), train.getBlocks(), "a value set by hand does what it did");
        ThreadingUtil.runOnLayout(() -> d.setValue("Express"));
        settle();
        assertEquals(List.of(a), train.getBlocks());
    }

    // as when another thread changes a Block just as train tracking starts to listen to it
    @Test
    public void testBlockChangedAsItIsFirstListenedTo() {
        Block busy = new Block("IBBusy") {
            @Override
            public synchronized void addPropertyChangeListener(java.beans.PropertyChangeListener listener) {
                super.addPropertyChangeListener(listener);
                setValue("changed at once " + getNumPropertyChangeListeners());
            }
        };
        InstanceManager.getDefault(BlockManager.class).register(busy);
        assertTrue(busy.getNumPropertyChangeListeners() > 0, "listened to");
    }

    @Test
    public void testReporterChanged() {
        use(true);
        Reporter old = Objects.requireNonNull(a.getReporter());
        a.setReporter(null);
        report(old, tag);
        assertFalse(train.isPlaced(), "no longer the Block's");
        assertNull(a.getReporter());
        a.setReporter(old);
        assertFalse(train.isPlaced(), "a report from before says nothing of now");
        report(old, tag);
        assertEquals(List.of(a), train.getBlocks());
    }

    private static RosterEntry entry(String id, int address) {
        RosterEntry entry = new RosterEntry();
        entry.setId(id);
        entry.setDccAddress(Integer.toString(address));
        return entry;
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initReporterManager();
        JUnitUtil.initIdTagManager();
        JUnitUtil.initDefaultUserMessagePreferences();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
        a = block("A");
        b = block("B");
        c = block("C");
        d = block("D");
        join(a, b);
        join(b, c);
        join(c, d);
        train = manager.newRecord("Express");
        tag = tag("0413276BC1");
        ThreadingUtil.runOnLayout(() -> {
            train.insertFirstRosterEntry(entry("Class 47", 3));
            train.addIdTag(tag);
        });
    }

    @AfterEach
    public void tearDown() {
        manager = null;
        train = null;
        tag = null;
        a = b = c = d = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
