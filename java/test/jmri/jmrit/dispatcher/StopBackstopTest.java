package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jmri.Block;
import jmri.EntryPoint;
import jmri.JmriException;
import jmri.Section;
import jmri.implementation.DefaultSection;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link StopBackstop}.
 * <p>
 * The Section has Blocks A and B. Block P is behind it, where a train enters
 * travelling forward; Block N is beyond it, where a train enters travelling in
 * reverse.
 */
public class StopBackstopTest {

    private Block p;
    private Block a;
    private Block b;
    private Block n;
    private Section section;
    private final List<String> stops = new ArrayList<>();
    private StopBackstop backstop;

    @Test
    public void testBlocksBeyondEachDirection() {
        assertEquals(List.of(n), StopBackstop.blocksBeyond(section, Section.FORWARD), "forward: beyond is N");
        assertEquals(List.of(p), StopBackstop.blocksBeyond(section, Section.REVERSE), "reverse: beyond is P");
    }

    @Test
    public void testBlockBeyondGoingOccupiedStopsTheTrainOnce() throws JmriException {
        backstop = new StopBackstop(section, List.of(n), a, block -> 1000.0, null, stops::add);
        n.setState(Block.OCCUPIED);
        n.setState(Block.UNOCCUPIED);
        n.setState(Block.OCCUPIED);
        assertEquals(1, stops.size(), "stopped once");
        assertTrue(stops.get(0).contains("N"), stops.get(0));
        assertTrue(backstop.isFinished());
    }

    /** The Block beyond is another train's by the time it goes occupied: that train is the one entering it. */
    @Test
    public void testBlockBeyondEnteredByAnotherTrain() throws JmriException {
        backstop = new StopBackstop(section, List.of(n), a, block -> 1000.0, null, stops::add);
        backstop.ignoreBlocks(block -> block == n);
        n.setState(Block.OCCUPIED);
        assertEquals(List.of(), stops, "not stopped");
        assertTrue(!backstop.isFinished(), "still guarding");
    }

    /** Told to stop 90 mm into Block A, with 100 mm from there to the end of the Section, it has 10 mm to go. */
    @Test
    public void testReckonsFromWhereTheHeadIs() {
        backstop = new StopBackstop(section, List.of(), a, block -> 100.0, () -> 100.0, stops::add);
        backstop.headIsInto(90.0);
        JUnitUtil.waitFor(200); // 20 mm at 100 mm/s
        backstop.reckon();
        assertEquals(1, stops.size(), "stopped at the end of the Section");
    }

    @Test
    public void testDisposedBackstopDoesNothing() throws JmriException {
        backstop = new StopBackstop(section, List.of(n), a, block -> 1000.0, null, stops::add);
        backstop.dispose();
        n.setState(Block.OCCUPIED);
        assertEquals(List.of(), stops, "no stop after dispose");
    }

    @Test
    public void testHeadEnteringABlockOfTheSectionDoesNotStop() {
        backstop = new StopBackstop(section, List.of(), a, block -> 1000.0, null, stops::add);
        backstop.headEntered(b);
        assertEquals(List.of(), stops);
        assertTrue(!backstop.isFinished());
    }

    @Test
    public void testHeadEnteringABlockBeyondTheSectionStops() {
        backstop = new StopBackstop(section, List.of(), a, block -> 1000.0, null, stops::add);
        backstop.headEntered(n);
        assertEquals(1, stops.size());
        assertTrue(stops.get(0).contains("N"), stops.get(0));
    }

    /**
     * At 1000 mm/s, 100 mm takes 100 ms: reckoning must stop the train soon
     * after.
     */
    @Test
    public void testReckoningStopsAtTheEndOfTheSection() {
        backstop = new StopBackstop(section, List.of(), a, block -> 100.0, () -> 1000.0, stops::add);
        JUnitUtil.waitFor(() -> !stops.isEmpty(), "reckoning did not stop the train");
        assertEquals(1, stops.size());
    }

    /**
     * A stationary train is never stopped by reckoning.
     */
    @Test
    public void testReckoningDoesNotStopAStandingTrain() {
        backstop = new StopBackstop(section, List.of(), a, block -> 100.0, () -> 0.0, stops::add);
        JUnitUtil.waitFor(5 * (int) StopBackstop.RECKON_INTERVAL_MS);
        assertEquals(List.of(), stops);
    }

    /**
     * At 1000 mm/s, needing 600 mm to stop in, a train with 1000 mm to go is
     * slowed once, after about 400 mm, and not stopped at the end where only
     * the Blocks beyond are watched.
     */
    @Test
    public void testSlowedOnceInTimeToStop() {
        java.util.concurrent.atomic.AtomicInteger slowed = new java.util.concurrent.atomic.AtomicInteger();
        backstop = new StopBackstop(section, List.of(), a, block -> 1000.0, null, stops::add);
        long start = System.nanoTime();
        backstop.slowInTime(() -> 1000.0, () -> 500.0, v -> 0.6 * v, slowed::incrementAndGet);
        JUnitUtil.waitFor(() -> slowed.get() > 0, "slowed");
        assertTrue(System.nanoTime() - start > 300_000_000L, "not until it had to be");
        JUnitUtil.waitFor(1000);
        assertEquals(1, slowed.get(), "once, as it hasn't come down to the 500 mm/s it was told");
        assertEquals(List.of(), stops);
    }

    /** Down to the speed it was told, and still short of its sensor, it is slowed again when it has to be. */
    @Test
    public void testSlowedAgainWhereThatIsNotEnough() {
        java.util.concurrent.atomic.AtomicReference<Double> speed = new java.util.concurrent.atomic.AtomicReference<>(1000.0);
        java.util.List<Double> slowedFrom = new java.util.concurrent.CopyOnWriteArrayList<>();
        backstop = new StopBackstop(section, List.of(), a, block -> 1000.0, null, stops::add);
        backstop.slowInTime(speed::get, speed::get, v -> 0.6 * v, () -> {
            slowedFrom.add(speed.get());
            speed.updateAndGet(v -> Math.max(250.0, v / 2.0));
        });
        JUnitUtil.waitFor(() -> slowedFrom.size() > 1, "slowed twice");
        assertEquals(List.of(1000.0, 500.0), slowedFrom.subList(0, 2));
        assertEquals(List.of(), stops);
    }

    /**
     * Each Block entered starts the reckoning again from its start: the length
     * still to go is that from the Block entered.
     */
    @Test
    public void testHeadEnteringABlockRestartsTheReckoning() {
        Map<Block, Double> remaining = Map.of(a, 1.0e9, b, 50.0);
        backstop = new StopBackstop(section, List.of(), a, remaining::get, () -> 1000.0, stops::add);
        JUnitUtil.waitFor(3 * (int) StopBackstop.RECKON_INTERVAL_MS);
        assertEquals(List.of(), stops, "a long way to go from A");
        backstop.headEntered(b);
        JUnitUtil.waitFor(() -> !stops.isEmpty(), "reckoning from B did not stop the train");
    }

    /**
     * Once the stopping sensor has stopped the train, a Block beyond going
     * occupied means the train has run past its Section: reported, once, and
     * the train is not stopped again.
     */
    @Test
    public void testAfterTheSensorABlockBeyondGoingOccupiedIsReported() throws JmriException {
        List<String> reports = new ArrayList<>();
        backstop = new StopBackstop(section, List.of(n), a, block -> 1000.0, null, stops::add);
        backstop.sensorStopped(reports::add);
        assertTrue(!backstop.isFinished(), "still watching after the sensor");
        n.setState(Block.OCCUPIED);
        n.setState(Block.UNOCCUPIED);
        n.setState(Block.OCCUPIED);
        assertEquals(1, reports.size(), "reported once");
        assertTrue(reports.get(0).contains("N"), reports.get(0));
        assertEquals(List.of(), stops, "not stopped again");
        assertTrue(backstop.isFinished());
    }

    @Test
    public void testAfterTheSensorHeadEnteringABlockBeyondIsReported() {
        List<String> reports = new ArrayList<>();
        backstop = new StopBackstop(section, List.of(), a, block -> 1000.0, null, stops::add);
        backstop.sensorStopped(reports::add);
        backstop.headEntered(b);
        assertEquals(List.of(), reports, "a Block of the Section is not past it");
        backstop.headEntered(n);
        assertEquals(1, reports.size());
        assertEquals(List.of(), stops);
    }

    /**
     * Given a speed again, the train is free to go on: the backstop is
     * disposed of, and a Block beyond going occupied is not reported.
     */
    @Test
    public void testAfterTheSensorDisposedBackstopReportsNothing() throws JmriException {
        List<String> reports = new ArrayList<>();
        backstop = new StopBackstop(section, List.of(n), a, block -> 1000.0, null, stops::add);
        backstop.sensorStopped(reports::add);
        backstop.dispose();
        n.setState(Block.OCCUPIED);
        assertEquals(List.of(), reports);
        assertEquals(List.of(), stops);
    }

    /**
     * Once the sensor has stopped the train, there is nothing to reckon: a
     * speed that would carry it past the end of the Section neither stops nor
     * reports it. At 1000 mm/s, 300 mm would be reached in 300 ms; the wait is
     * twice that.
     */
    @Test
    public void testAfterTheSensorNothingIsReckoned() {
        List<String> reports = new ArrayList<>();
        backstop = new StopBackstop(section, List.of(), a, block -> 300.0, () -> 1000.0, stops::add);
        backstop.sensorStopped(reports::add);
        JUnitUtil.waitFor(6 * (int) StopBackstop.RECKON_INTERVAL_MS);
        assertEquals(List.of(), reports);
        assertEquals(List.of(), stops);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        p = new Block("IB_P", "P");
        a = new Block("IB_A", "A");
        b = new Block("IB_B", "B");
        n = new Block("IB_N", "N");
        section = new DefaultSection("TS1", "Section AB");
        section.addBlock(a);
        section.addBlock(b);
        EntryPoint enterForward = new EntryPoint(a, p, "East");
        enterForward.setTypeForward();
        section.addToForwardList(enterForward);
        EntryPoint enterReverse = new EntryPoint(b, n, "West");
        enterReverse.setTypeReverse();
        section.addToReverseList(enterReverse);
    }

    @AfterEach
    public void tearDown() {
        if (backstop != null) {
            backstop.dispose();
        }
        JUnitUtil.tearDown();
    }
}
