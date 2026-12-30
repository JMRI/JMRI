package jmri.jmrit.roster.swing.speedprofile;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link SpeedTableSearch}, with a simulated decoder and motor whose
 * speed rises with the table value a little irregularly.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SpeedTableSearchTest {

    private static final int[] ALL = IntStream.rangeClosed(1, 28).toArray();

    /** The speed a table value gives, mm/s: it moves from 4, bends over towards the top, and is uneven on the way. */
    private static double motor(double value) {
        double v = value - 4;
        return v <= 0 ? 0 : 2.4 * v - 0.0025 * v * v + 1.5 * Math.sin(v / 9);
    }

    /** What a decoder does at a throttle setting between two entries of its table. */
    static double inForce(int[] table, double position) {
        int low = Math.min(27, (int) position);
        return table[low] + (position - low) * (table[low + 1] - table[low]);
    }

    private final Random random = new Random(700);

    /** Measure steps with a set error, up to the fraction given either way. */
    private void measure(int[] table, double[] positions, List<Integer> steps, double error, double[] speeds,
            double[] uncertainties) {
        for (int n : steps) {
            double v = motor(inForce(table, positions[n]));
            speeds[n] = v * (1 + error * (2 * random.nextDouble() - 1));
            uncertainties[n] = v * error;
        }
    }

    private static void assertRising(int[] table) {
        for (int n = 1; n <= 28; n++) {
            assertTrue(table[n] >= 1 && table[n] <= 255, Arrays.toString(table));
            assertTrue(n == 1 || table[n] > table[n - 1], "rising at " + n + ": " + Arrays.toString(table));
        }
    }

    /** Match as the tool does, and return the steps that end outside tolerance by their true speeds. */
    private List<Integer> match(SpeedTableSearch search, double[] positions, double error) {
        double[] speeds = new double[29];
        double[] uncertainties = new double[29];
        List<Integer> all = new ArrayList<>();
        IntStream.of(ALL).forEach(all::add);
        measure(search.getValues(), positions, all, error, speeds, uncertainties);
        search.first(speeds);
        assertRising(search.getValues());
        List<Integer> steps = search.getMatched();
        for (int pass = 1; pass <= SpeedMatch.PASSES && !steps.isEmpty(); pass++) {
            measure(search.getValues(), positions, steps, error, speeds, uncertainties);
            steps = search.refine(speeds, uncertainties, steps);
            assertRising(search.getValues());
        }
        List<Integer> outside = new ArrayList<>();
        for (int n : search.getMatched()) {
            if (search.isOutside(n, motor(inForce(search.getValues(), positions[n])), 0)) {
                outside.add(n);
            }
        }
        return outside;
    }

    @Test
    public void testStraightLineToStart() {
        double[] positions = new ThrottleSteps(28, 1 / 28f).getPositions();
        int[] v = new SpeedTableSearch(ALL, positions, p -> p).getValues();
        assertEquals(9, v[1]);
        assertEquals(128, v[14], 1);
        assertEquals(255, v[28]);
        assertRising(v);
    }

    /** Targets well within the loco's range are reached at every step, but for what one in a table value makes. */
    @Test
    public void testReachesToleranceWithinThePasses() {
        for (int numSteps : new int[]{28, 126}) {
            double[] positions = new ThrottleSteps(numSteps, 1f / numSteps).getPositions();
            SpeedTableSearch search = new SpeedTableSearch(ALL, positions, p -> 15 + 13 * (p - 1));
            List<Integer> outside = match(search, positions, 0);
            for (int n : outside) {
                double off = Math.abs(motor(inForce(search.getValues(), positions[n])) - search.getTarget(n));
                assertTrue(off <= 1.3, "step " + n + " is as near as a whole value goes: " + off + " mm/s");
                assertTrue(n <= 4, "only the slowest can be outside for that: " + outside);
            }
        }
    }

    /** With readings up to 1% out either way, the true speeds are still close. */
    @Test
    public void testReadingsWithAnError() {
        double[] positions = new ThrottleSteps(126, 1 / 126f).getPositions();
        for (int i = 0; i < 20; i++) {
            SpeedTableSearch search = new SpeedTableSearch(ALL, positions, p -> 15 + 13 * (p - 1));
            match(search, positions, 0.01);
            for (int n = 5; n <= 28; n++) {
                double v = motor(inForce(search.getValues(), positions[n]));
                assertEquals(1.0, v / search.getTarget(n), 0.035, "step " + n + " of try " + i);
            }
        }
    }

    /** A loco that isn't fast enough is set as fast as it goes, and those steps are outside; the rest match. */
    @Test
    public void testTooFastForTheLoco() {
        double[] positions = new ThrottleSteps(28, 1 / 28f).getPositions();
        double most = motor(255);
        SpeedTableSearch search = new SpeedTableSearch(ALL, positions, p -> most * 1.3 * p / 28);
        List<Integer> outside = match(search, positions, 0);
        assertEquals(255, search.getValues()[28]);
        assertTrue(outside.containsAll(List.of(23, 24, 25, 26, 27, 28)), outside.toString());
        assertTrue(outside.stream().noneMatch(n -> n >= 5 && n <= 20), outside.toString());
    }

    /** Steps above the highest speed aren't matched, and rise by one each. */
    @Test
    public void testStepsAboveTheHighestSpeed() {
        double[] positions = new ThrottleSteps(28, 1 / 28f).getPositions();
        SpeedTableSearch search = new SpeedTableSearch(ALL, positions, p -> Math.min(12 * p, 180));
        assertEquals(15, search.getTop());
        assertEquals(15, search.getMatched().size());
        match(search, positions, 0);
        int[] v = search.getValues();
        for (int n = 16; n <= 28; n++) {
            assertEquals(v[n - 1] + 1, v[n]);
        }
        assertFalse(search.isOutside(15, motor(v[15]), 0));
    }

    /** Values at which the loco doesn't move say nothing but that. */
    @Test
    public void testSlowStepsThatDidNotMove() {
        double[] positions = new ThrottleSteps(28, 1 / 28f).getPositions();
        SpeedTableSearch search = new SpeedTableSearch(ALL, positions, p -> 10 * p);
        double[] speeds = new double[29];
        for (int n = 4; n <= 28; n++) {
            speeds[n] = 2 * (search.getValues()[n] - 27); // it starts to move at 27
        }
        search.first(speeds);
        assertEquals(32, search.getValues()[1], 1, "10 mm/s");
        assertEquals(77, search.getValues()[10], 1, "100 mm/s");
        assertRising(search.getValues());
    }

    /** Only some steps measured: the entries between follow them. */
    @Test
    public void testSomeStepsMeasured() {
        double[] positions = new ThrottleSteps(28, 1 / 28f).getPositions();
        int[] some = {7, 14, 28};
        SpeedTableSearch search = new SpeedTableSearch(some, positions, p -> 10 * p);
        double[] speeds = new double[29];
        double[] uncertainties = new double[29];
        for (int n : some) {
            speeds[n] = 2 * search.getValues()[n];
        }
        search.first(speeds);
        assertEquals(70, search.getValues()[14], 1);
        speeds[7] = 70;
        speeds[14] = 120; // 20 mm/s slow of its target now
        speeds[28] = 280;
        assertEquals(List.of(14), search.refine(speeds, uncertainties, List.of(7, 14, 28)));
        int[] v = search.getValues();
        assertTrue(v[14] > 75, Arrays.toString(v));
        assertEquals(35, v[7], 1);
        assertTrue(v[10] > 51 && v[21] > 107, "those between moved too: " + Arrays.toString(v));
        assertRising(v);
    }

    @Test
    public void testReverseTrim() {
        assertEquals(128, SpeedTableSearch.reverseTrim(new double[]{50, 100}, new double[]{50, 100}));
        assertEquals(142, SpeedTableSearch.reverseTrim(new double[]{50, 100}, new double[]{45, 90}));
        assertEquals(255, SpeedTableSearch.reverseTrim(new double[]{100}, new double[]{10}), "no more than there is");
        assertEquals(128, SpeedTableSearch.reverseTrim(new double[0], new double[0]), "nothing measured");
    }

    /** ESU's first and last entries are fixed: CV2 and CV5 stretch the table to the same values. */
    @Test
    public void testCvs() {
        int[] table = new int[29];
        for (int n = 1; n <= 28; n++) {
            table[n] = 10 + 6 * n;
        }
        Map<String, Integer> cvs = SpeedTableSearch.toCvs(table, false);
        assertEquals(28, cvs.size());
        assertEquals(16, cvs.get("67"));
        assertEquals(178, cvs.get("94"));

        Map<String, Integer> esu = SpeedTableSearch.toCvs(table, true);
        assertEquals(16, esu.get("2"));
        assertEquals(178, esu.get("5"));
        assertFalse(esu.containsKey("67") || esu.containsKey("94"), "fixed");
        assertEquals(28, esu.size());
        for (int n = 2; n < 28; n++) {
            double value = 16 + (178 - 16) * (esu.get(Integer.toString(66 + n)) - 1) / 254.0;
            assertEquals(table[n], value, 0.5, "entry " + n);
        }
    }

    @Test
    public void testThrottleSteps() {
        assertTrue(ThrottleSteps.isSupported(28));
        assertTrue(ThrottleSteps.isSupported(jmri.SpeedStepMode.NMRA_DCC_128.numSteps));
        assertFalse(ThrottleSteps.isSupported(14));
        ThrottleSteps s = new ThrottleSteps(126, 1 / 126f);
        assertEquals(1f, s.getSetting(28), 1e-6f);
        assertEquals(1 / 126f, s.getSetting(1), 1e-6f);
        double[] p = s.getPositions();
        for (int n = 1; n <= 28; n++) {
            assertEquals(n, p[n], 0.11);
            assertEquals(s.getSetting(n) * 126, ThrottleSteps.toStep128(p[n]), 1e-4);
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
