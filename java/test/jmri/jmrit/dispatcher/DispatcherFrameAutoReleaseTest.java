package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import jmri.Section;
import jmri.jmrit.dispatcher.ActiveTrain.TrainDetection;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for the final auto-release check of an exited Section,
 * {@link DispatcherFrame#sectionNotRequiredByTrainLength}.
 * <p>
 * Each test uses a train running through Sections A, B, C, D in that order.
 */
public class DispatcherFrameAutoReleaseTest {

    private ActiveTrain at;
    private final List<Section> sections = new ArrayList<>();
    private final List<AllocatedSection> allocated = new ArrayList<>();

    /**
     * Build Sections A to D.
     * @param lengthMM length of each Section
     */
    private void buildTransit(int lengthMM) {
        at = mock(ActiveTrain.class);
        when(at.getTrainName()).thenReturn("Test");
        when(at.getAllocatedSectionList()).thenReturn(allocated);
        for (String name : new String[]{"A", "B", "C", "D"}) {
            Section s = mock(Section.class);
            when(s.getDisplayName()).thenReturn(name);
            when(s.getActualLength()).thenReturn(lengthMM);
            when(s.getOccupancy()).thenReturn(Section.UNOCCUPIED);
            sections.add(s);
            AllocatedSection as = mock(AllocatedSection.class);
            when(as.getSection()).thenReturn(s);
            when(as.getSectionName()).thenReturn(name);
            allocated.add(as);
        }
        for (int i = 0; i < allocated.size() - 1; i++) {
            when(allocated.get(i).getNextSection()).thenReturn(sections.get(i + 1));
        }
    }

    /**
     * Place the detected head of the train in a Section; all earlier
     * Sections have been entered and exited.
     * @param index Section index (0 = A)
     */
    private void headIn(int index) {
        for (int i = 0; i < allocated.size(); i++) {
            when(allocated.get(i).getExited()).thenReturn(i < index);
            when(sections.get(i).getOccupancy()).thenReturn(i == index ? Section.OCCUPIED : Section.UNOCCUPIED);
        }
    }

    private AutoActiveTrain autoTrain(long trainLengthMM) {
        AutoActiveTrain aat = mock(AutoActiveTrain.class);
        AutoActiveTrain.AutoEngineer engineer = mock(AutoActiveTrain.AutoEngineer.class);
        when(engineer.isStopped()).thenReturn(false);
        when(aat.getHeadAtLeastInto(org.mockito.ArgumentMatchers.any())).thenReturn(-1.0f); // place not known
        when(aat.getAutoEngineer()).thenReturn(engineer);
        when(aat.getMaxTrainLengthMM()).thenReturn(trainLengthMM);
        when(at.getAutoActiveTrain()).thenReturn(aat);
        return aat;
    }

    private boolean releaseA() {
        return DispatcherFrame.sectionNotRequiredByTrainLength(true, at, allocated.get(0));
    }

    @Test
    public void testEarlierHoldDecisionIsKept() {
        buildTransit(1000);
        headIn(2);
        for (TrainDetection td : TrainDetection.values()) {
            when(at.getTrainDetection()).thenReturn(td);
            assertFalse(DispatcherFrame.sectionNotRequiredByTrainLength(false, at, allocated.get(0)),
                    "a Section already held must stay held for " + td);
        }
    }

    @Test
    public void testWholeTrainReleasedOnceExited() {
        buildTransit(1000);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_WHOLETRAIN);
        headIn(1);
        assertTrue(releaseA());
    }

    @Test
    public void testHeadOnlyDispatchedTrainReleasedByLength() {
        buildTransit(1000);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        when(at.getAutoActiveTrain()).thenReturn(null);
        when(at.getMaxTrainLengthMM()).thenReturn(800L);
        headIn(1);
        assertFalse(releaseA(), "head in B, tail may still be in A");
        headIn(2);
        assertTrue(releaseA(), "B is longer than the train");
    }

    @Test
    public void testHeadOnlyDispatchedTrainLongerThanSection() {
        buildTransit(500);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        when(at.getAutoActiveTrain()).thenReturn(null);
        when(at.getMaxTrainLengthMM()).thenReturn(800L);
        headIn(2);
        assertFalse(releaseA(), "only B (500) exited beyond A, train is 800");
        headIn(3);
        assertTrue(releaseA(), "B and C (1000) exited beyond A");
    }

    @Test
    public void testHeadOnlyWithoutLengthIsHeld() {
        buildTransit(1000);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        when(at.getAutoActiveTrain()).thenReturn(null);
        when(at.getMaxTrainLengthMM()).thenReturn(0L);
        when(at.firstNoLengthWarning()).thenReturn(true, false);
        headIn(2);
        assertFalse(releaseA(), "length unknown, keep");
        headIn(3);
        assertFalse(releaseA(), "length unknown, still keep");
        JUnitAppender.assertWarnMessage("Test: has no Max Train Length, Sections behind it will not be released automatically.");
    }

    @Test
    public void testHeadOnlyAutoTrainWithoutLengthIsHeld() {
        buildTransit(1000);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        autoTrain(0);
        headIn(3);
        assertFalse(releaseA());
    }

    @Test
    public void testScriptAutoTrainUsesAutoActiveTrainLength() {
        buildTransit(1000);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        when(at.getMaxTrainLengthMM()).thenReturn(0L);
        autoTrain(800);
        headIn(1);
        assertFalse(releaseA());
        headIn(2);
        assertTrue(releaseA());
    }

    @Test
    public void testHeadOnlyAutoTrainReleasedByLength() {
        buildTransit(1000);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        autoTrain(800);
        headIn(1);
        assertFalse(releaseA(), "head in B, moving");
        headIn(2);
        assertTrue(releaseA(), "B is longer than the train");
    }

    @Test
    public void testHeadOnlyAutoTrainLongerThanSection() {
        buildTransit(500);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        autoTrain(800);
        headIn(2);
        assertFalse(releaseA(), "only B (500) exited beyond A, train is 800");
        headIn(3);
        assertTrue(releaseA(), "B and C (1000) exited beyond A");
    }

    @Test
    public void testHeadOnlyAutoTrainWithoutEngineer() {
        buildTransit(1000);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        AutoActiveTrain aat = autoTrain(800);
        when(aat.getAutoEngineer()).thenReturn(null);
        headIn(2);
        assertTrue(releaseA());
    }

    /**
     * Also place the detected tail of the train in a Section behind the head.
     * @param index Section index (0 = A)
     */
    private void tailIn(int index) {
        when(sections.get(index).getOccupancy()).thenReturn(Section.OCCUPIED);
    }

    @Test
    public void testHeadAndTailNotHeldByLength() {
        // the tail is detected, and the earlier checks keep any Section
        // ahead of the last occupied one, so length is not used
        buildTransit(500);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADANDTAIL);
        when(at.getAutoActiveTrain()).thenReturn(null);
        when(at.getMaxTrainLengthMM()).thenReturn(800L);
        headIn(1);
        assertTrue(releaseA(), "head in B: only B (500) beyond A, train is 800, but A is not checked by length");
        tailIn(1);
        headIn(2);
        assertTrue(releaseA(), "tail in B, head in C");
    }

    @Test
    public void testHeadAndTailAutoNotHeldByLength() {
        buildTransit(500);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADANDTAIL);
        autoTrain(800);
        headIn(1);
        assertTrue(releaseA(), "head in B: A is not checked by length");
    }

    @Test
    public void testHeadAndTailWithoutLengthIsNotHeld() {
        buildTransit(1000);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADANDTAIL);
        when(at.getAutoActiveTrain()).thenReturn(null);
        headIn(1);
        assertTrue(releaseA(), "no train length needed, and no warning");
    }

    /**
     * Stop an automatic train.
     */
    private void stopped(AutoActiveTrain aat) {
        when(aat.getAutoEngineer().isStopped()).thenReturn(true);
    }

    @Test
    public void testStoppedAndFitsCounts() {
        // stopped with no stopping sensor and not by its speed profile, as by
        // the next Section becoming occupied: the whole train is still in B
        buildTransit(1000);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        stopped(autoTrain(800));
        headIn(1);
        assertTrue(releaseA(), "stopped in B, and fits in B (1000)");
    }

    @Test
    public void testStoppedOnEntryDoesNotCount() {
        // stopped as soon as it entered B, as a Head Only train is: its tail may still be in A
        buildTransit(1000);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        AutoActiveTrain aat = autoTrain(800);
        stopped(aat);
        when(aat.isStoppedShortIn(allocated.get(1))).thenReturn(true);
        headIn(1);
        assertFalse(releaseA(), "stopped on entering B: it need not be wholly in B");
    }

    /** Where its place in the Section is known, it counts once the train's length of it is behind the head. */
    @Test
    public void testStoppedPartWayAlongCountsOnceAllOfItIsIn() {
        buildTransit(1000);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        AutoActiveTrain aat = autoTrain(800);
        stopped(aat);
        headIn(1);
        when(aat.getHeadAtLeastInto(allocated.get(1))).thenReturn(300.0f);
        assertFalse(releaseA(), "300 mm into B: its tail is in A");
        when(aat.getHeadAtLeastInto(allocated.get(1))).thenReturn(850.0f);
        assertTrue(releaseA(), "850 mm into B: all of it is in B");
    }

    /**
     * It may turn round before Section A is looked at. Its Sections are then
     * in the order it goes back through them, with A the last. Kept, A was
     * never free for it to go back into, and it stood for good.
     */
    @Test
    public void testTurnedRoundIsStillClearByLength() {
        buildTransit(500);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        stopped(autoTrain(800));
        headIn(3);
        AllocatedSection a = allocated.get(0);
        AllocatedSection b = allocated.get(1);
        java.util.Collections.reverse(allocated);
        assertTrue(DispatcherFrame.sectionNotRequiredByTrainLength(true, at, a),
                "the train (800) is in D, C and B (500 each)");
        assertFalse(DispatcherFrame.sectionNotRequiredByTrainLength(true, at, b), "it may be in B");
        when(sections.get(2).getOccupancy()).thenReturn(Section.OCCUPIED);
        assertTrue(DispatcherFrame.sectionNotRequiredByTrainLength(true, at, a), "its loco is partly in C still");
        assertFalse(DispatcherFrame.sectionNotRequiredByTrainLength(true, at, b), "it may be in B");
    }

    /**
     * The head is in a Section at the end of the trip: that one and all
     * before it have been entered.
     * @param index Section index (0 = A)
     */
    private void tripEndsIn(int index) {
        headIn(index);
        for (int i = 0; i < allocated.size(); i++) {
            when(allocated.get(i).getEntered()).thenReturn(i <= index);
        }
    }

    @Test
    public void testTripEndHeadOnlyKeepsSectionsByLength() {
        buildTransit(500);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        AutoActiveTrain aat = autoTrain(800);
        stopped(aat);
        when(aat.isStoppedShortIn(allocated.get(3))).thenReturn(true);
        tripEndsIn(3);
        assertEquals(List.of(allocated.get(2), allocated.get(1)), DispatcherFrame.sectionsTrainMayStandIn(at),
                "the train (800) may reach back over C and B (500 each), not A");
    }

    @Test
    public void testTripEndHeadOnlyStoppedWhollyInItsSectionKeepsNone() {
        buildTransit(1000);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        stopped(autoTrain(800));
        tripEndsIn(3);
        assertEquals(List.of(), DispatcherFrame.sectionsTrainMayStandIn(at));
    }

    @Test
    public void testTripEndHeadOnlyWithoutLengthKeepsNone() {
        buildTransit(500);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        tripEndsIn(3);
        assertEquals(List.of(), DispatcherFrame.sectionsTrainMayStandIn(at), "as before, with no length to go by");
    }

    @Test
    public void testTripEndHeadAndTailKeepsSectionsBetweenThem() {
        buildTransit(500);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADANDTAIL);
        autoTrain(1200);
        tripEndsIn(3);
        tailIn(1);
        assertEquals(List.of(allocated.get(2)), DispatcherFrame.sectionsTrainMayStandIn(at),
                "C is between the tail in B and the head in D");
    }

    @Test
    public void testTripEndEntireTrainKeepsNone() {
        buildTransit(500);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_WHOLETRAIN);
        autoTrain(1200);
        tripEndsIn(3);
        assertEquals(List.of(), DispatcherFrame.sectionsTrainMayStandIn(at), "what it is in shows occupied");
    }

    @Test
    public void testMovingDoesNotCount() {
        buildTransit(1000);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        autoTrain(800);
        headIn(1);
        assertFalse(releaseA(), "still moving in B: its tail may still be in A");
    }

    @Test
    public void testStoppedCountsOnlyIfTheTrainFits() {
        buildTransit(500);
        when(at.getTrainDetection()).thenReturn(TrainDetection.TRAINDETECTION_HEADONLY);
        AutoActiveTrain aat = autoTrain(800);
        stopped(aat);
        when(aat.getStopBySpeedProfile()).thenReturn(true); // even stopped by its speed profile
        headIn(2);
        assertFalse(releaseA(), "stopped in C, but the train (800) is longer than C (500): only B counts");
    }

    private TrainInfo trainInfo(TrainDetection detection, float lengthScaleMeters) {
        TrainInfo info = new TrainInfo();
        info.setTrainName("T1");
        info.setTrainDetection(detection);
        info.setMaxTrainLengthScaleMeters(lengthScaleMeters);
        return info;
    }

    @Test
    public void testLengthRequiredWhenTailNotAlwaysDetected() {
        assertNotNull(DispatcherFrame.checkTrainLength(trainInfo(TrainDetection.TRAINDETECTION_HEADONLY, 0)));
        assertNotNull(DispatcherFrame.checkTrainLength(trainInfo(TrainDetection.TRAINDETECTION_HEADANDTAIL, 0)));
        assertNull(DispatcherFrame.checkTrainLength(trainInfo(TrainDetection.TRAINDETECTION_HEADONLY, 20)));
        assertNull(DispatcherFrame.checkTrainLength(trainInfo(TrainDetection.TRAINDETECTION_HEADANDTAIL, 20)));
    }

    @Test
    public void testLengthNotRequiredForEntireTrain() {
        assertNull(DispatcherFrame.checkTrainLength(trainInfo(TrainDetection.TRAINDETECTION_WHOLETRAIN, 0)));
    }

    @Test
    public void testLengthErrorNamesTrainAndDetection() {
        String msg = DispatcherFrame.checkTrainLength(trainInfo(TrainDetection.TRAINDETECTION_HEADONLY, 0));
        assertTrue(msg.contains("T1"), msg);
        assertTrue(msg.contains(Bundle.getMessage("TrainDetectionHeadOnly")), msg);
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
