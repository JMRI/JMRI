package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.SensorManager;
import jmri.jmrit.trainrecord.TrainTrackingMeasurements.Measurement;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Each detector's delay, from the differences train tracking measures.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class DetectorDelaysTest {

    private SensorManager sm;

    private Block block(String name, int number) {
        Block b = new Block("IB" + number, name);
        b.setLength(400);
        b.setSensor("IS" + number);
        sm.provideSensor("IS" + number);
        InstanceManager.getDefault(BlockManager.class).register(b);
        return b;
    }

    /**
     * A way through near, left for far, fitted from three crossings at
     * different speeds with the far detector reporting offset seconds later
     * than the near one.
     */
    private static Measurement fitted(Block from, Block near, Block far, double offset) {
        Measurement m = new Measurement(near, from, far);
        for (double profile : new double[]{100, 200, 400}) {
            m.add(400 / profile + offset, 400, profile);
        }
        assertTrue(m.isFitted());
        return m;
    }

    private static double delay(DetectorDelays delays, Block b) {
        Double d = delays.getDelay(b);
        assertNotNull(d, b.getDisplayName());
        return d == null ? Double.NaN : d;
    }

    private static double difference(DetectorDelays delays, Block later, Block earlier) {
        Double d = delays.getDifference(later, earlier);
        assertNotNull(d);
        return d == null ? Double.NaN : d;
    }

    private static DetectorDelays.Group group(DetectorDelays delays, Block b) {
        DetectorDelays.Group g = delays.getGroup(b);
        if (g == null) {
            return fail("no group for " + b.getDisplayName());
        }
        return g;
    }

    private static double given(TrainTrackingMeasurements measurements, Block b) {
        Double d = measurements.getGivenDetectorDelays().get(b);
        assertNotNull(d);
        return d == null ? Double.NaN : d;
    }

    @Test
    public void testDifferencesWithoutAnAnchorAreLowerBounds() {
        Block a = block("A", 1);
        Block b = block("B", 2);
        Block c = block("C", 3);
        Block d = block("D", 4);
        // B's detector 0.2 s later than A's; C's 0.1 s earlier than B's
        DetectorDelays delays = new DetectorDelays(
                List.of(fitted(d, a, b, 0.2), fitted(a, b, c, -0.1)), Map.of());

        assertEquals(0.0, delay(delays, a), 1e-9, "A is the earliest, so taken as 0");
        assertEquals(0.2, delay(delays, b), 1e-9);
        assertEquals(0.1, delay(delays, c), 1e-9);
        assertFalse(delays.isKnownOutright(b), "a lower bound: nothing anchors it");
        assertEquals(0.1, difference(delays, b, c), 1e-9, "differences are known all the same");
        assertNull(delays.getDelay(d), "D's detector isn't joined to any other by a fitted way through");
        assertEquals(1, delays.getGroups().size());
        assertTrue(group(delays, a).isConsistent());
        assertEquals(0.0, group(delays, a).getResidual(), 0.0, "no more ways through than needed");
    }

    @Test
    public void testAnAnchorGivesEveryDelayInItsGroup() {
        Block a = block("A", 1);
        Block b = block("B", 2);
        Block c = block("C", 3);
        Map<Block, Double> anchors = new LinkedHashMap<>();
        anchors.put(b, 0.25);
        DetectorDelays delays = new DetectorDelays(
                List.of(fitted(c, a, b, 0.2), fitted(a, b, c, -0.1)), anchors);

        assertEquals(0.05, delay(delays, a), 1e-9);
        assertEquals(0.25, delay(delays, b), 1e-9);
        assertEquals(0.15, delay(delays, c), 1e-9);
        assertTrue(delays.isKnownOutright(a));
        assertSame(b, group(delays, a).getAnchors().get(0));
    }

    @Test
    public void testAnAnchorOnlyReachesItsOwnGroup() {
        Block a = block("A", 1);
        Block b = block("B", 2);
        Block c = block("C", 3);
        Block d = block("D", 4);
        Block e = block("E", 5);
        Map<Block, Double> anchors = new LinkedHashMap<>();
        anchors.put(a, 0.1);
        DetectorDelays delays = new DetectorDelays(
                List.of(fitted(e, a, b, 0.2), fitted(e, c, d, 0.3)), anchors);

        assertEquals(2, delays.getGroups().size());
        assertTrue(delays.isKnownOutright(b));
        assertFalse(delays.isKnownOutright(d));
        assertEquals(0.0, delay(delays, c), 1e-9);
        assertEquals(0.3, delay(delays, d), 1e-9);
        assertNull(delays.getDifference(b, d), "not in one group");
    }

    @Test
    public void testALoopIsReconciledAndItsDisagreementShown() {
        Block a = block("A", 1);
        Block b = block("B", 2);
        Block c = block("C", 3);
        // round a loop the differences should add up to 0; these add up to 0.03 s
        List<Measurement> agree = List.of(fitted(c, a, b, 0.1), fitted(a, b, c, 0.1), fitted(b, c, a, -0.17));
        DetectorDelays delays = new DetectorDelays(agree, Map.of());
        DetectorDelays.Group g = group(delays, a);
        assertEquals(0.01, g.getResidual(), 1e-6, "0.03 s shared equally between three ways through");
        assertTrue(g.isConsistent());
        assertEquals(0.09, difference(delays, b, a), 1e-6);

        // a Block whose length is wrong puts one way through out by much more
        List<Measurement> disagree = List.of(fitted(c, a, b, 0.1), fitted(a, b, c, 0.1), fitted(b, c, a, 0.4));
        assertFalse(group(new DetectorDelays(disagree, Map.of()), a).isConsistent());
    }

    @Test
    public void testAnchorsThatDisagreeWithTheDifferences() {
        Block a = block("A", 1);
        Block b = block("B", 2);
        Block c = block("C", 3);
        Map<Block, Double> anchors = new LinkedHashMap<>();
        anchors.put(a, 0.1);
        anchors.put(b, 0.1);
        // the measured difference says B is 0.5 s later than A
        DetectorDelays delays = new DetectorDelays(List.of(fitted(c, a, b, 0.5)), anchors);
        assertEquals(0.5, group(delays, a).getResidual(), 1e-9);
        assertFalse(group(delays, a).isConsistent());
    }

    /**
     * A delay given for a detector is used whatever has been measured; one
     * worked out is used only where the measurements agree, and is never
     * less than 0, as no detector reports a train before it arrives.
     */
    @Test
    public void testDelaysThatCanBeUsed() {
        Block a = block("A", 1);
        Block b = block("B", 2);
        Block c = block("C", 3);
        Block d = block("D", 4);
        Map<Block, Double> anchors = new LinkedHashMap<>();
        anchors.put(a, 0.1);
        anchors.put(b, 0.1);
        // the measured difference says B is 0.5 s later than A, and D 0.2 s later than B
        DetectorDelays disagree = new DetectorDelays(List.of(fitted(c, a, b, 0.5), fitted(a, b, d, 0.2)), anchors);
        assertFalse(group(disagree, a).isConsistent());
        assertEquals(0.1, disagree.getUsableDelay(a), 1e-9, "as given");
        assertEquals(0.1, disagree.getUsableDelay(b), 1e-9, "as given");
        assertNull(disagree.getUsableDelay(d), "worked out from figures that disagree");
        assertNull(disagree.getUsableDelay(c), "nothing known");

        // B's detector given as reporting at once, and A's measured to report 0.2 s before it
        DetectorDelays early = new DetectorDelays(List.of(fitted(c, a, b, 0.2)), Map.of(b, 0.0));
        assertEquals(-0.2, delay(early, a), 1e-9);
        assertEquals(0, early.getUsableDelay(a), 1e-9);
        assertEquals(0, early.getUsableDelay(b), 1e-9);
    }

    /**
     * A way through near, left for far, crossed at two speeds, each crossing
     * two hundredths of a second off the line through them all: one that
     * says far's detector reports offset seconds later than near's.
     */
    private static Measurement scattered(Block from, Block near, Block far, double offset, int times) {
        Measurement m = new Measurement(near, from, far);
        for (int i = 0; i < times; i++) {
            for (double profile : new double[]{400, 200}) {
                double onTheLine = 0.97 * 400 / profile + offset;
                m.add(onTheLine + 0.02, 400, profile);
                m.add(onTheLine - 0.02, 400, profile);
            }
        }
        assertEquals(offset, m.getDetectorOffset(), 1e-9, "what the line through the crossings says");
        return m;
    }

    @Test
    public void testAnOffsetIsUsedOnlyAsFarAsItsCrossingsAreSureOfIt() {
        Block a = block("A", 1);
        Block b = block("B", 2);
        Block c = block("C", 3);

        // four crossings, whose scatter alone could make the line say this much
        Measurement chance = scattered(c, a, b, 0.05, 1);
        assertEquals(0.0, chance.getSureDetectorOffset(), 0.0);
        assertEquals(0.0, delay(new DetectorDelays(List.of(chance), Map.of()), b), 0.0,
                "B's detector may be as quick as A's, so a train isn't put further on in B");
        assertEquals(0.0, delay(new DetectorDelays(List.of(scattered(c, a, b, -0.05, 1)), Map.of()), a), 0.0,
                "nor in A, where B's looks the quicker");

        // the same scatter can't account for this much: nearly all of it is used at once, and more as more agree
        double four = scattered(c, a, b, 0.35, 1).getSureDetectorOffset();
        double forty = scattered(c, a, b, 0.35, 10).getSureDetectorOffset();
        assertEquals(0.337, four, 0.001);
        assertEquals(0.349, forty, 0.001);
        assertEquals(-four, scattered(c, a, b, -0.35, 1).getSureDetectorOffset(), 1e-9);
    }

    @Test
    public void testOnlyFittedWaysThroughAreUsed() {
        Block a = block("A", 1);
        Block b = block("B", 2);
        Block c = block("C", 3);
        Measurement oneSpeed = new Measurement(b, a, c);
        oneSpeed.add(2.0, 400, 200.0);
        oneSpeed.add(2.1, 400, 200.0);
        oneSpeed.add(2.2, 400, 200.0);
        DetectorDelays delays = new DetectorDelays(List.of(oneSpeed), Map.of());
        assertTrue(delays.getGroups().isEmpty());
        assertNull(delays.getDelay(b));
    }

    @Test
    public void testAGivenDelayWithNothingMeasured() {
        Block a = block("A", 1);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        measurements.setDetectorDelay(a, 0.15);
        DetectorDelays delays = measurements.getDetectorDelays();
        assertEquals(0.15, delay(delays, a), 1e-9);
        assertTrue(delays.isKnownOutright(a));
        assertEquals(0.15, given(measurements, a), 1e-9);

        measurements.clearDetectorDelay(a);
        assertNull(measurements.getDetectorDelays().getDelay(a));
        assertTrue(measurements.getGivenDetectorDelays().isEmpty());
    }

    @Test
    public void testAGivenDelayMustBeZeroOrMore() {
        Block a = block("A", 1);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        assertThrows(IllegalArgumentException.class, () -> measurements.setDetectorDelay(a, -0.1));
        assertThrows(IllegalArgumentException.class, () -> measurements.setDetectorDelay(a, Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> measurements.setDetectorDelay(a, Double.POSITIVE_INFINITY));
        assertTrue(measurements.getGivenDetectorDelays().isEmpty());
    }

    @Test
    public void testFromTheMeasurementsKept() {
        Block a = block("A", 1);
        Block b = block("B", 2);
        Block c = block("C", 3);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        List<Measurement> none = new ArrayList<>(measurements.getMeasurements());
        assertTrue(none.isEmpty());
        assertNotNull(measurements.getDetectorDelays());
        assertTrue(measurements.getDetectorDelays().getGroups().isEmpty());
        assertNull(measurements.getDetectorDelays().getDifference(a, b));
        assertNull(measurements.getDetectorDelays().getGroup(c));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        // no connections, so no layout hardware: the internal sensors are simulated trains' detectors
        JUnitUtil.initConnectionConfigManager();
        sm = InstanceManager.getDefault(SensorManager.class);
    }

    @AfterEach
    public void tearDown() {
        sm = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
