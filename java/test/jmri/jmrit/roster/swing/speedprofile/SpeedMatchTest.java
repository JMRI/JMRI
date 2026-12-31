package jmri.jmrit.roster.swing.speedprofile;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.concurrent.ConcurrentHashMap;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.PowerManager;
import jmri.ProgListener;
import jmri.ProgrammerException;
import jmri.jmrix.bachrus.speedmatcher.StartingMomentum;
import jmri.progdebugger.ProgDebugger;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link SpeedMatch}, with a decoder that obeys its speed table and
 * runs that take no time.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SpeedMatchTest {

    private static final double LENGTH = 500;

    /** The decoder: takes the CVs written, but for any set to be refused or not answered. */
    private static class Decoder extends ProgDebugger {
        final Map<Integer, Integer> cvs = new ConcurrentHashMap<>();
        final List<String> writes = new ArrayList<>();
        volatile int refused = -1;
        volatile int silent = -1;
        volatile int thrown = -1;

        @Override
        public void writeCV(String cv, int value, ProgListener p) throws ProgrammerException {
            int n = Integer.parseInt(cv);
            writes.add(cv + "=" + value);
            if (n == thrown) {
                throw new ProgrammerException("busy");
            }
            if (n != refused && n != silent) {
                cvs.put(n, value);
            }
            if (n != silent) {
                ThreadingUtil.runOnLayoutEventually(() -> p.programmingOpReply(value,
                        n == refused ? ProgListener.NoAck : ProgListener.OK));
            }
        }

        double value(double position, boolean esu) {
            int low = Math.min(27, (int) position);
            double a = entry(low, esu);
            return a + (position - low) * (entry(low + 1, esu) - a);
        }

        private double entry(int n, boolean esu) {
            if (!esu) {
                return cvs.get(66 + n);
            }
            double e = n == 1 ? 1 : n == 28 ? 255 : cvs.get(66 + n);
            return cvs.get(2) + (cvs.get(5) - cvs.get(2)) * (e - 1) / 254;
        }
    }

    /** Runs that say what the decoder and its motor would do. */
    private class Runs implements SpeedRuns {
        boolean cancelled = false;
        int count = 0;
        int failAt = -1;
        int stopAt = -1;

        @Override
        public void run(float setting, boolean forward, double timeout, Listener listener) {
            assertFalse(cancelled, "no run after it is over");
            assertEquals(0, decoder.cvs.get(3), "no momentum while it is measured");
            assertEquals(0, decoder.cvs.get(4), "no momentum while it is measured");
            count++;
            if (count == failAt) {
                ThreadingUtil.runOnLayoutEventually(() -> listener.failed("derailed"));
                return;
            }
            if (count == stopAt) {
                ThreadingUtil.runOnLayoutEventually(() -> match.stop());
                return;
            }
            double v = decoder.value(Math.round(setting * 28), esu);
            double trim = forward ? 1 : 0.9 * decoder.cvs.getOrDefault(95, 128) / 128.0;
            double speed = Math.max(0, 2.2 * (v - 3) + 1.5 * Math.sin(v / 9)) * trim * motor;
            ThreadingUtil.runOnLayoutEventually(() -> listener.measured(speed, 0.001 * speed));
        }

        @Override
        public void cancel() {
            cancelled = true;
        }
    }

    private final Decoder decoder = new Decoder();
    private Runs runs;
    private SpeedMatch match;
    private boolean esu = false;
    private double motor = 1;
    private volatile String outcome;
    private volatile String details;
    private volatile SortedMap<Integer, float[]> profile;

    private void start(SpeedTableSearch.Target target, boolean trim) {
        match = new SpeedMatch(decoder, runs, new ThrottleSteps(28, 1 / 28f), LENGTH, 0,
                new SpeedMatch.Options(target, new StartingMomentum(12, 7), esu, trim, 0), new SpeedMatch.Listener() {
            @Override
            public void status(String status) {
            }

            @Override
            public void profiled(SortedMap<Integer, float[]> speeds) {
                profile = speeds;
            }

            @Override
            public void finished(String how, String what) {
                assertNull(outcome, "told once");
                details = what;
                outcome = how;
            }
        });
        match.writeIntervalMs = 0;
        match.replyTimeoutMs = 200;
        ThreadingUtil.runOnLayout(() -> match.start());
        JUnitUtil.waitFor(() -> outcome != null, "it is over");
        assertTrue(runs.cancelled, "the loco is stopped");
    }

    private void assertMomentumBack() {
        assertEquals(12, decoder.cvs.get(3));
        assertEquals(7, decoder.cvs.get(4));
        assertTrue(outcome.endsWith("Momentum put back: CV 3 = 12, CV 4 = 7."), outcome);
        assertTrue(details.contains("CV 3 = 12, CV 4 = 7"), details);
    }

    private void assertMatched(int from) {
        for (int n = from; n <= 28; n++) {
            double v = decoder.value(n, esu);
            double speed = 2.2 * (v - 3) + 1.5 * Math.sin(v / 9);
            assertEquals(1.0, speed / (16 * n), 0.02, "step " + n);
        }
    }

    @Test
    public void testMatchesAndPutsMomentumBack() {
        start(p -> 16 * p, true);
        assertTrue(outcome.startsWith("Match done"), outcome);
        assertMomentumBack();
        assertMatched(6);
        assertEquals(128, decoder.cvs.get(66));
        assertEquals(142, decoder.cvs.get(95), 1, "reverse was 10% slow");
        assertEquals(List.of("3=0", "4=0"), decoder.writes.subList(0, 2), "momentum first");
        assertEquals(28, profile.size());
        float[] top = profile.get(1000);
        assertEquals(448, top[0], 9);
        assertEquals(top[0], top[1], 5, "as fast in reverse");
        assertTrue(details.contains("Written: ") && details.contains("CV 94 = "), details);
        // the first profile, two checks at most, three in reverse and the final profile both ways
        assertTrue(runs.count <= 28 + 2 * 28 + 3 + 2 * 28, runs.count + " runs");
    }

    @Test
    public void testEsu() {
        esu = true;
        start(p -> 16 * p, true);
        assertMomentumBack();
        assertMatched(6);
        assertFalse(decoder.cvs.containsKey(67) || decoder.cvs.containsKey(94), "its fixed entries aren't written");
    }

    /** With reverse left alone CV95 is never written, as NCE decoders use it differently. */
    @Test
    public void testReverseLeftAlone() {
        start(p -> 16 * p, false);
        assertFalse(decoder.cvs.containsKey(95));
        assertTrue(profile.get(1000)[1] < profile.get(1000)[0] * 0.95f);
        assertMomentumBack();
    }

    /** Steps the loco can't reach are listed, with how far out they are. */
    @Test
    public void testListsWhatItCannotReach() {
        start(p -> 25 * p, true);
        assertTrue(outcome.startsWith("Match done, but "), outcome);
        assertTrue(details.contains("step 28 (-20."), details);
        assertFalse(details.contains("step 15 ("), details);
        assertNotNull(profile, "it still has its new profile");
        assertMomentumBack();
    }

    @Test
    public void testStepsAboveTheHighestSpeed() {
        start(p -> Math.min(16 * p, 240), true);
        assertTrue(details.contains("Steps above 15 "), details);
        assertEquals(28, profile.size(), "all are in the profile");
        assertMomentumBack();
    }

    @Test
    public void testStopped() {
        runs.stopAt = 5;
        start(p -> 16 * p, true);
        assertTrue(outcome.startsWith("Match stopped."), outcome);
        assertMomentumBack();
        assertNull(profile);
        assertTrue(details.contains("Left written in the decoder: CV 66 = 128, CV 95 = 128, CV 67 = 9, "), details);
    }

    @Test
    public void testRunFails() {
        runs.failAt = 40;
        start(p -> 16 * p, true);
        assertTrue(outcome.startsWith("derailed"), outcome);
        assertMomentumBack();
    }

    @Test
    public void testLocoDoesNotMove() {
        motor = 0;
        start(p -> 16 * p, true);
        assertTrue(outcome.contains("too slow at speed table step 28"), outcome);
        assertEquals(1, runs.count);
        assertMomentumBack();
    }

    @Test
    public void testWriteRefused() {
        decoder.refused = 70;
        start(p -> 16 * p, true);
        assertTrue(outcome.startsWith("Match stopped: CV 70 could not be written (error"), outcome);
        assertEquals(0, runs.count);
        assertMomentumBack();
        assertTrue(details.contains("CV 69 = 27") && !details.contains("CV 70 = "), details);
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("CV 70 not written");
    }

    @Test
    public void testWriteNotAnswered() {
        decoder.silent = 70;
        start(p -> 16 * p, true);
        assertTrue(outcome.startsWith("Match stopped: CV 70 could not be written (no reply)"), outcome);
        assertMomentumBack();
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("CV 70 not written");
    }

    @Test
    public void testProgrammerBusy() {
        decoder.thrown = 70;
        start(p -> 16 * p, true);
        assertTrue(outcome.startsWith("Match stopped: CV 70 could not be written (busy)"), outcome);
        assertMomentumBack();
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("CV 70 not written");
    }

    /** The very first write is refused: the loco may have taken it, so its momentum is put back all the same. */
    @Test
    public void testFirstWriteRefusedAndMomentumNotPutBack() {
        decoder.refused = 3;
        start(p -> 16 * p, true);
        assertTrue(outcome.startsWith("Match stopped: CV 3 could not be written"), outcome);
        assertTrue(outcome.contains("Momentum NOT put back (error"), outcome);
        assertTrue(outcome.endsWith("set CV 3 to 12 and CV 4 to 7."), outcome);
        assertTrue(details.contains("Nothing else was written."), details);
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("CV 3 not written");
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("Speed matching: Momentum NOT put back");
    }

    /** CV 3 gets no reply when the momentum is put back: CV 4 is put back all the same. */
    @Test
    public void testSecondMomentumCvPutBackWithoutTheFirst() {
        decoder.silent = 3;
        start(p -> 16 * p, true);
        assertEquals(List.of("3=0", "3=12", "4=7"), decoder.writes);
        assertEquals(7, decoder.cvs.get(4));
        assertTrue(outcome.endsWith("Momentum NOT put back (no reply): set CV 3 to 12 and CV 4 to 7."), outcome);
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("CV 3 not written");
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("Speed matching: Momentum NOT put back");
    }

    @Test
    public void testPowerOffWhenItEnds() throws JmriException {
        JUnitUtil.initDebugPowerManager();
        InstanceManager.getDefault(PowerManager.class).setPower(PowerManager.OFF);
        runs.failAt = 3;
        start(p -> 16 * p, true);
        assertTrue(outcome.contains("Momentum NOT put back (track power is off): set CV 3 to 12 and CV 4 to 7."), outcome);
        assertEquals(0, decoder.cvs.get(3), "not written with no power");
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("Speed matching: Momentum NOT put back");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        runs = new Runs();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
