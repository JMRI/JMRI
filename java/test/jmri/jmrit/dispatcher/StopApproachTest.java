package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import jmri.jmrit.roster.RosterSpeedProfile.SpeedLeg;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * The speeds a train keeps as it comes up to a stop, and where the fixes
 * expected on the way put them.
 * <p>
 * A train may run at 228 mm/s, its caution speed is 88 mm/s and its crawl
 * 30 mm/s, and it slows at 40 mm/s/s: from 228 to 88 mm/s in 553 mm, from 88
 * to 30 mm/s in 85.55 mm.
 */
public class StopApproachTest {

    private static final float LINE = 228.0f;
    private static final float CAUTION = 88.0f;
    private static final float CRAWL = 30.0f;
    private static final float TO_CAUTION = 553.0f;
    private static final float TO_CRAWL = 85.55f;
    private static final StopApproach.Slowing SLOWING =
            (from, to) -> from <= to ? 0.0f : (from * from - to * to) / 80.0f;
    /** A train whose decoder lets it slow in half the distance it usually slows in. */
    private static final StopApproach.Slowing HARDER = new StopApproach.Slowing() {
        @Override
        public float distance(float from, float to) {
            return SLOWING.distance(from, to);
        }

        @Override
        public float least(float from, float to) {
            return SLOWING.distance(from, to) / 2.0f;
        }
    };
    /** No plan before this one for the same stop. */
    private static final float FIRST_PLAN = Float.POSITIVE_INFINITY;

    private static StopApproach plan(float distance, float now, Float... fixes) {
        return new StopApproach(distance, now, LINE, CAUTION, CRAWL, SLOWING, Arrays.asList(fixes),
                0.0f, false, FIRST_PLAN);
    }

    private static void assertLegs(StopApproach a, float... endAndDistance) {
        List<SpeedLeg> legs = a.getLegs();
        assertEquals(endAndDistance.length / 2, legs.size(), a.toString());
        for (int i = 0; i < legs.size(); i++) {
            assertEquals(endAndDistance[2 * i], legs.get(i).getEndSpeed(), 0.01f, "end speed of leg " + i + " of " + a);
            assertEquals(endAndDistance[2 * i + 1], legs.get(i).getDistance(), 0.5f, "distance of leg " + i + " of " + a);
        }
    }

    private static float length(StopApproach a) {
        float mm = 0.0f;
        for (SpeedLeg leg : a.getLegs()) {
            mm += leg.getDistance();
        }
        return mm;
    }

    /**
     * A 300 mm train stopping 900 mm into a Block: its head enters the Block
     * 900 mm out, and its tail leaves the Block behind 600 mm out. That is
     * too far out to crawl from, so the train is at caution 1 s before it,
     * and crawls for the last 2 s.
     */
    @Test
    public void testLastFixTooFarToCrawlFromIsTakenAtCaution() {
        StopApproach a = plan(2400.0f, LINE, 900.0f, 600.0f);
        assertEquals(60.0f, a.getCrawlFromMm(), 0.01f, "crawls for 2 s");
        assertEquals(688.0f, a.getCautionFromMm(), 0.01f, "at caution 1 s before the fix 600 mm out");
        assertEquals(688.0f + TO_CAUTION, a.getSlowingBeginsMm(), 0.5f);
        assertLegs(a, LINE, 2400.0f - 688.0f - TO_CAUTION, CAUTION, TO_CAUTION, CAUTION, 688.0f - 60.0f - TO_CRAWL,
                CRAWL, TO_CRAWL, CRAWL, 60.0f);
        assertTrue(a.isHold(0));
        assertFalse(a.isHold(1));
        assertTrue(a.isHold(2));
        assertFalse(a.isHold(3));
        assertTrue(a.isHold(4));
        assertEquals(2400.0f, length(a), 0.5f, "the legs cover the distance");
    }

    /**
     * An 800 mm train: its tail leaves the Block behind 100 mm out, which is
     * taken at the crawl, and the Block before that 700 mm out, which is
     * taken at caution.
     */
    @Test
    public void testLastFixNearTheStopIsTakenAtTheCrawl() {
        StopApproach a = plan(2400.0f, LINE, 900.0f, 700.0f, 100.0f);
        assertEquals(130.0f, a.getCrawlFromMm(), 0.01f, "at the crawl 1 s before the fix 100 mm out");
        assertEquals(788.0f, a.getCautionFromMm(), 0.01f, "at caution 1 s before the fix 700 mm out");
        assertLegs(a, LINE, 2400.0f - 788.0f - TO_CAUTION, CAUTION, TO_CAUTION, CAUTION, 788.0f - 130.0f - TO_CRAWL,
                CRAWL, TO_CRAWL, CRAWL, 130.0f);
    }

    /**
     * A fix too far out to run at caution from: the train is brought down
     * for it to the lowest speed that takes it on from the fix in 15 s,
     * above caution but below the speed it would otherwise have there. Only
     * a fix so far out that this is the speed it may run at anyway is passed
     * at that speed.
     */
    @Test
    public void testFixTooFarOutToRunAtCautionFrom() {
        // 15 s at caution is 1320 mm, from where the train slows to the crawl, 145.55 mm out
        StopApproach a = plan(3000.0f, LINE, 1300.0f);
        assertEquals(CAUTION, a.getCautionMms(), 0.01f);
        assertEquals(1388.0f, a.getCautionFromMm(), 0.01f, "at caution 1 s before the fix");

        a = plan(3000.0f, LINE, 1700.0f);
        float faster = a.getCautionMms();
        assertEquals(107.6f, faster, 0.5f, "above caution, well below the 228 mm/s it may run at");
        assertEquals(1700.0f + faster, a.getCautionFromMm(), 0.01f, "at that speed 1 s before the fix");
        float toCrawl = SLOWING.distance(faster, CRAWL);
        assertEquals(14.0f, (1700.0f - 60.0f - toCrawl) / faster, 0.05f, "and for 14 s after it");
        float toFaster = SLOWING.distance(LINE, faster);
        assertLegs(a, LINE, 3000.0f - 1700.0f - faster - toFaster, faster, toFaster,
                faster, 1700.0f + faster - 60.0f - toCrawl, CRAWL, toCrawl, CRAWL, 60.0f);

        a = plan(4000.0f, LINE, 3800.0f);
        assertEquals(CAUTION, a.getCautionMms(), 0.01f, "the fix is passed at the speed the train may run at");
        assertEquals(60.0f + TO_CRAWL + 2.0f * CAUTION, a.getCautionFromMm(), 0.01f, "then caution for 2 s");
    }

    @Test
    public void testNoFixesAhead() {
        StopApproach a = plan(2400.0f, LINE);
        assertEquals(60.0f, a.getCrawlFromMm(), 0.01f);
        assertEquals(60.0f + TO_CRAWL + 176.0f, a.getCautionFromMm(), 0.01f);
        assertEquals(2400.0f, length(a), 0.5f);
    }

    @Test
    public void testFixesNotAheadOfTheTrainAreIgnored() {
        StopApproach a = plan(2400.0f, LINE, 2400.0f, 3000.0f);
        assertEquals(60.0f, a.getCrawlFromMm(), 0.01f);
        assertEquals(60.0f + TO_CRAWL + 176.0f, a.getCautionFromMm(), 0.01f);
    }

    /**
     * The train runs on 15 mm after it is told to stop: it is told 15 mm
     * short, and a fix nearer the stop than that is of no use.
     */
    @Test
    public void testAllowsForTheRunAfterTheStopCommand() {
        StopApproach a = new StopApproach(2400.0f, LINE, LINE, CAUTION, CRAWL, SLOWING,
                Arrays.asList(150.0f, 10.0f), 15.0f, false, FIRST_PLAN);
        assertEquals(180.0f, a.getCrawlFromMm(), 0.01f, "the fix 150 mm out, not the one 10 mm out");
        assertEquals(2400.0f - 15.0f, length(a), 0.5f, "told to stop 15 mm short");
        assertEquals(CRAWL, a.getLegs().get(a.getLegs().size() - 1).getEndSpeed(), 0.01f);
    }

    /**
     * A train that something else stops, such as a stopping sensor, holds
     * its crawl to the stopping point.
     */
    @Test
    public void testHoldsTheCrawlToTheEnd() {
        StopApproach a = new StopApproach(2400.0f, LINE, LINE, CAUTION, CRAWL, SLOWING,
                Collections.emptyList(), 15.0f, true, FIRST_PLAN);
        assertEquals(60.0f, a.getCrawlFromMm(), 0.01f);
        assertEquals(2400.0f, length(a), 0.5f);
        assertEquals(CRAWL, a.getLegs().get(a.getLegs().size() - 1).getEndSpeed(), 0.01f);
    }

    /**
     * Too late to be at caution where it is wanted, but with room to be at
     * it before it must slow for the crawl: slows at once.
     */
    @Test
    public void testLateForCautionSlowsAtOnce() {
        StopApproach a = plan(800.0f, LINE);
        assertLegs(a, CAUTION, TO_CAUTION, CAUTION, 800.0f - TO_CAUTION - 60.0f - TO_CRAWL, CRAWL, TO_CRAWL, CRAWL, 60.0f);
    }

    /**
     * No room to slow as it usually does: it slows to the crawl over the
     * room there is, keeping 1 s of crawl before the stop.
     */
    @Test
    public void testNoRoomSlowsOverTheRoomThereIs() {
        StopApproach a = plan(300.0f, LINE);
        assertLegs(a, CRAWL, 270.0f, CRAWL, 30.0f);
        // nearer still: over half of what is left
        a = plan(40.0f, LINE);
        assertLegs(a, CRAWL, 20.0f, CRAWL, 20.0f);
    }

    @Test
    public void testAtItsStoppingPointAlready() {
        assertTrue(plan(0.0f, LINE).getLegs().isEmpty());
        StopApproach a = new StopApproach(10.0f, CRAWL, LINE, CAUTION, CRAWL, SLOWING, Collections.emptyList(),
                15.0f, false, FIRST_PLAN);
        assertTrue(a.getLegs().isEmpty(), "within the distance it runs on after the stop command");
    }

    /**
     * A train below its crawl, as when it starts from a stand near its
     * stopping point, is brought up to its caution speed where it can keep
     * that for two seconds before it must slow for the crawl, and otherwise
     * to its crawl: not to the speed it may run at.
     */
    @Test
    public void testFromAStand() {
        StopApproach a = plan(500.0f, 0.0f);
        assertEquals(CAUTION, a.getStartMms(), 0.01f);
        assertLegs(a, CAUTION, 500.0f - 60.0f - TO_CRAWL, CRAWL, TO_CRAWL, CRAWL, 60.0f);
        a = plan(300.0f, 0.0f);
        assertEquals(CRAWL, a.getStartMms(), 0.01f, "caution only for 1.8 s: not worth it");
        assertLegs(a, CRAWL, 300.0f);
        a = plan(100.0f, 0.0f);
        assertEquals(CRAWL, a.getStartMms(), 0.01f);
        assertLegs(a, CRAWL, 100.0f);
    }

    /**
     * A train that is moving is never taken faster than it is going: one at
     * its crawl after its last fix keeps its crawl to the stop, though there
     * is room to run at caution again.
     */
    @Test
    public void testNeverTakenFasterThanItIsGoing() {
        StopApproach a = plan(500.0f, CRAWL);
        assertEquals(CRAWL, a.getStartMms(), 0.01f);
        assertLegs(a, CRAWL, 500.0f);
        a = plan(2400.0f, CAUTION);
        assertEquals(CAUTION, a.getStartMms(), 0.01f);
        assertLegs(a, CAUTION, 2400.0f - 60.0f - TO_CRAWL, CRAWL, TO_CRAWL, CRAWL, 60.0f);
    }

    /**
     * A train running between its crawl and caution keeps its speed until
     * it must slow for the crawl.
     */
    @Test
    public void testBetweenCautionAndCrawlInTheCrawlZone() {
        StopApproach a = plan(140.0f, 60.0f);
        assertEquals(60.0f, a.getStartMms(), 0.01f);
        float need = SLOWING.distance(60.0f, CRAWL);
        assertLegs(a, 60.0f, 140.0f - 60.0f - need, CRAWL, need, CRAWL, 60.0f);
    }

    @Test
    public void testMayRunNoFasterThanCaution() {
        // the speed it may run at is its caution speed: one slowing, to the crawl
        StopApproach a = new StopApproach(2400.0f, 60.0f, 60.0f, CAUTION, CRAWL, SLOWING, Collections.emptyList(),
                0.0f, false, FIRST_PLAN);
        float need = SLOWING.distance(60.0f, CRAWL);
        assertEquals(60.0f + need + 120.0f, a.getCautionFromMm(), 0.01f);
        assertEquals(60.0f + need, a.getSlowingBeginsMm(), 0.01f, "nothing to slow for until the crawl");
        assertLegs(a, 60.0f, 2400.0f - 60.0f - need, CRAWL, need, CRAWL, 60.0f);
    }

    @Test
    public void testMayRunNoFasterThanTheCrawl() {
        StopApproach a = new StopApproach(2400.0f, 20.0f, 20.0f, CAUTION, CRAWL, SLOWING, Collections.emptyList(),
                0.0f, false, FIRST_PLAN);
        assertLegs(a, 20.0f, 2400.0f);
        assertEquals(40.0f, a.getSlowingBeginsMm(), 0.01f);
    }

    /**
     * A train running faster than it may, as when the speed it may run at
     * has just been lowered, slows to that at once.
     */
    @Test
    public void testFasterThanItMayRun() {
        StopApproach a = new StopApproach(2400.0f, LINE, 150.0f, CAUTION, CRAWL, SLOWING, Collections.emptyList(),
                0.0f, false, FIRST_PLAN);
        float toLine = SLOWING.distance(LINE, 150.0f);
        float toCaution = SLOWING.distance(150.0f, CAUTION);
        float cautionFrom = 60.0f + TO_CRAWL + 176.0f;
        assertLegs(a, 150.0f, toLine, 150.0f, 2400.0f - toLine - cautionFrom - toCaution, CAUTION, toCaution,
                CAUTION, 176.0f, CRAWL, TO_CRAWL, CRAWL, 60.0f);
    }

    /**
     * Caution and crawl within a twentieth of each other are one speed.
     */
    @Test
    public void testCautionAndCrawlOneSpeed() {
        StopApproach a = new StopApproach(2400.0f, LINE, LINE, 31.0f, CRAWL, SLOWING, Collections.emptyList(),
                0.0f, false, FIRST_PLAN);
        float need = SLOWING.distance(LINE, CRAWL);
        assertEquals(60.0f, a.getCautionFromMm(), 0.01f);
        assertLegs(a, LINE, 2400.0f - 60.0f - need, CRAWL, need, CRAWL, 60.0f);
    }

    /**
     * A fix has shown the train to be further on than it was taken to be:
     * 1100 mm out at the speed it may run at, where it slows to caution in
     * 553 mm and is to be at caution 688 mm out, for the fix 600 mm out. One
     * whose decoder lets it slow in half that slows over the 412 mm there
     * is; one that cannot slow harder than it usually does is at caution only
     * after the fix.
     */
    @Test
    public void testSlowsHarderToBeAtCautionBeforeItsFix() {
        StopApproach a = new StopApproach(1100.0f, LINE, LINE, CAUTION, CRAWL, HARDER, Arrays.asList(900.0f, 600.0f),
                0.0f, false, FIRST_PLAN);
        assertLegs(a, CAUTION, 412.0f, CAUTION, 688.0f - 60.0f - TO_CRAWL, CRAWL, TO_CRAWL, CRAWL, 60.0f);

        a = plan(1100.0f, LINE, 900.0f, 600.0f);
        assertLegs(a, CAUTION, TO_CAUTION, CAUTION, 1100.0f - TO_CAUTION - 60.0f - TO_CRAWL, CRAWL, TO_CRAWL,
                CRAWL, 60.0f);
    }

    /**
     * Without the room even for that, the train slows as hard as it can
     * where that has it at caution by the fix; where it does not, it slows
     * as it usually does.
     */
    @Test
    public void testSlowsAsHardAsItCanToBeAtCautionByItsFix() {
        float least = TO_CAUTION / 2.0f;
        StopApproach a = new StopApproach(900.0f, LINE, LINE, CAUTION, CRAWL, HARDER, Arrays.asList(600.0f),
                0.0f, false, FIRST_PLAN);
        assertLegs(a, CAUTION, least, CAUTION, 900.0f - least - 60.0f - TO_CRAWL, CRAWL, TO_CRAWL, CRAWL, 60.0f);

        a = new StopApproach(850.0f, LINE, LINE, CAUTION, CRAWL, HARDER, Arrays.asList(600.0f), 0.0f, false,
                FIRST_PLAN);
        assertLegs(a, CAUTION, TO_CAUTION, CAUTION, 850.0f - TO_CAUTION - 60.0f - TO_CRAWL, CRAWL, TO_CRAWL,
                CRAWL, 60.0f);
    }

    /**
     * A fix can be late, never early. A train that has begun to slow for
     * its stop, and that a fix then shows to have more room than it was
     * taken to have, goes on slowing and runs the room at caution; as a
     * first plan it would have kept its speed over it.
     */
    @Test
    public void testATrainSlowingForItsStopGoesOnSlowing() {
        float need = SLOWING.distance(200.0f, CAUTION);
        float room = 1500.0f - 688.0f - need;
        StopApproach a = new StopApproach(1500.0f, 200.0f, LINE, CAUTION, CRAWL, SLOWING,
                Arrays.asList(900.0f, 600.0f), 0.0f, false, 0.0f);
        assertLegs(a, CAUTION, need, CAUTION, room + 688.0f - 60.0f - TO_CRAWL, CRAWL, TO_CRAWL, CRAWL, 60.0f);
        assertEquals(0.0f, a.getSecondsToSlowing(), 0.001f);
        assertEquals(1500.0f, length(a), 0.5f, "the legs cover the distance");

        a = new StopApproach(1500.0f, 200.0f, LINE, CAUTION, CRAWL, SLOWING, Arrays.asList(900.0f, 600.0f),
                0.0f, false, FIRST_PLAN);
        assertLegs(a, 200.0f, room, CAUTION, need, CAUTION, 688.0f - 60.0f - TO_CRAWL, CRAWL, TO_CRAWL,
                CRAWL, 60.0f);
        assertEquals(room / 200.0f, a.getSecondsToSlowing(), 0.001f);
    }

    /**
     * A train that the plan before had begin to slow in 1 s keeps its speed
     * for no more than that, however much room a fix shows it to have.
     */
    @Test
    public void testBeginsToSlowNoLaterThanThePlanBeforeHadIt() {
        StopApproach a = new StopApproach(2400.0f, LINE, LINE, CAUTION, CRAWL, SLOWING,
                Arrays.asList(900.0f, 600.0f), 0.0f, false, 1.0f);
        float room = 2400.0f - 688.0f - TO_CAUTION;
        assertLegs(a, LINE, LINE, CAUTION, TO_CAUTION, CAUTION, room - LINE + 688.0f - 60.0f - TO_CRAWL,
                CRAWL, TO_CRAWL, CRAWL, 60.0f);
        assertEquals(1.0f, a.getSecondsToSlowing(), 0.001f);
    }

    /**
     * A train at its caution speed keeps that speed until it must slow for
     * its crawl, whatever the plan before had it do: it has slowed for its
     * stop.
     */
    @Test
    public void testATrainAtCautionKeepsItsSpeed() {
        StopApproach a = new StopApproach(700.0f, CAUTION, LINE, CAUTION, CRAWL, SLOWING, Arrays.asList(600.0f),
                0.0f, false, 0.0f);
        assertLegs(a, CAUTION, 700.0f - 60.0f - TO_CRAWL, CRAWL, TO_CRAWL, CRAWL, 60.0f);
        assertEquals((700.0f - 60.0f - TO_CRAWL) / CAUTION, a.getSecondsToSlowing(), 0.001f);
    }

    /**
     * Slowing to the speed it may run at is not slowing for its stop, but
     * it takes some of the time the train has before it is to: here 1.95 of
     * 2 s, so it keeps the speed it may run at for 0.05 s.
     */
    @Test
    public void testTimeToSlowingCountsSlowingToTheSpeedItMayRunAt() {
        StopApproach a = new StopApproach(2400.0f, LINE, 150.0f, CAUTION, CRAWL, SLOWING,
                Collections.emptyList(), 0.0f, false, 2.0f);
        float toLine = SLOWING.distance(LINE, 150.0f);
        float toCaution = SLOWING.distance(150.0f, CAUTION);
        float cautionFrom = 60.0f + TO_CRAWL + 176.0f;
        float kept = 150.0f * (2.0f - 2.0f * toLine / (LINE + 150.0f));
        assertEquals(7.5f, kept, 0.5f);
        assertLegs(a, 150.0f, toLine, 150.0f, kept, CAUTION, toCaution,
                CAUTION, 2400.0f - toLine - kept - toCaution - cautionFrom + 176.0f, CRAWL, TO_CRAWL, CRAWL, 60.0f);
        assertEquals(2.0f, a.getSecondsToSlowing(), 0.001f);
        assertTrue(Float.isInfinite(plan(2400.0f, CRAWL).getSecondsToSlowing()), "a train at its crawl does not slow");
    }

    /**
     * The option is kept in a train's information file only when chosen.
     */
    @Test
    public void testKeptInTrainInfoOnlyWhenChosen(@TempDir Path dir) throws Exception {
        JUnitUtil.resetProfileManager();
        TrainInfoFile file = new TrainInfoFile();
        file.setFileLocation(dir.toString() + File.separator);
        TrainInfo info = new TrainInfo();
        info.setTransitName("T");
        info.setTrainName("Train");
        file.writeTrainInfo(info, "off.xml");
        assertFalse(Files.readString(dir.resolve("off.xml")).contains("approachstops"), "written as before");
        assertFalse(file.readTrainInfo("off.xml").getApproachStops());
        info.setApproachStops(true);
        file.writeTrainInfo(info, "on.xml");
        assertTrue(file.readTrainInfo("on.xml").getApproachStops());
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
