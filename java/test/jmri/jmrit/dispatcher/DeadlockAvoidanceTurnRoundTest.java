package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;

import jmri.Block;
import jmri.Section;
import jmri.Transit;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Prevent Deadlock: a train on its way back to its start is given its way out
 * again only once it has turned round there, but is never kept back for good.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class DeadlockAvoidanceTurnRoundTest {

    private static final long WAIT = DeadlockAvoidance.STARVED_MS;

    private DeadlockAvoidance avoidance;
    private DispatcherFrame dispatcher;
    private ActiveTrain train;
    private AutoActiveTrain.AutoEngineer engineer;

    @Test
    public void testOnlyWhileItComesBack() {
        assertTrue(avoidance.hasToTurnRoundFirst(train, 0));
        assertTrue(avoidance.hasToTurnRoundFirst(train, 10 * WAIT), "however long it runs");
        when(train.isAllocationReversed()).thenReturn(true);
        assertFalse(avoidance.hasToTurnRoundFirst(train, 0), "it still wants track of its way back");
        when(train.isAllocationReversed()).thenReturn(false);
        when(train.isTransitReversed()).thenReturn(false);
        assertFalse(avoidance.hasToTurnRoundFirst(train, 0), "it has turned round");
    }

    @Test
    public void testATrainThatStandsIsNotKeptBackForGood() {
        when(engineer.isStopped()).thenReturn(true);
        assertTrue(avoidance.hasToTurnRoundFirst(train, 1000));
        assertTrue(avoidance.hasToTurnRoundFirst(train, 1000 + WAIT - 1));
        assertFalse(avoidance.hasToTurnRoundFirst(train, 1000 + WAIT));
        assertFalse(avoidance.hasToTurnRoundFirst(train, 1000 + 2 * WAIT));
        when(engineer.isStopped()).thenReturn(false);
        assertTrue(avoidance.hasToTurnRoundFirst(train, 1000 + 2 * WAIT), "on the move again");
        when(engineer.isStopped()).thenReturn(true);
        assertTrue(avoidance.hasToTurnRoundFirst(train, 1000 + 3 * WAIT), "timed afresh");
    }

    /** With every train waiting and the fast clock stopped, nothing else has the requests looked at again. */
    @Test
    public void testTheRequestsAreLookedAtAgain() {
        avoidance.setStarvedTime(200);
        assertTrue(avoidance.hasToTurnRoundFirst(train, 0));
        assertTrue(avoidance.hasToTurnRoundFirst(train, 0));
        verify(dispatcher, timeout(5000).times(1)).queueScanOfAllocationRequests(); // once for both
        when(engineer.isStopped()).thenReturn(true);
        assertTrue(avoidance.hasToTurnRoundFirst(train, 1000));
        verify(dispatcher, timeout(5000).times(2)).queueScanOfAllocationRequests();
        assertFalse(avoidance.hasToTurnRoundFirst(train, 1200));
    }

    /** One longer than either platform may be stopped on its way back until it is given more track. */
    @Test
    public void testATrainThatDoesNotFitDoesNotWait() {
        when(train.getMaxTrainLengthMM()).thenReturn(914L);
        assertTrue(avoidance.hasToTurnRoundFirst(train, 0));
        when(train.getMaxTrainLengthMM()).thenReturn(1000L);
        assertFalse(avoidance.hasToTurnRoundFirst(train, 0), "longer than where it turned");
        when(train.getMaxTrainLengthMM()).thenReturn(1300L);
        assertFalse(avoidance.hasToTurnRoundFirst(train, 0), "longer than its start too");
        when(train.getMaxTrainLengthMM()).thenReturn(0L);
        assertFalse(avoidance.hasToTurnRoundFirst(train, 0), "its length isn't known");
    }

    @Test
    public void testATrainDrivenByHandDoesNotWait() {
        when(train.getMode()).thenReturn(ActiveTrain.MANUAL);
        assertFalse(avoidance.hasToTurnRoundFirst(train, 0));
    }

    /** It goes back through Sections it still holds: they keep their places in its list, with new numbers. */
    @Test
    public void testATrainGoingBackHoldsWhatItGoesIntoFirst() {
        AllocatedSection line = allocated(3);
        AllocatedSection points = allocated(4);
        AllocatedSection platform = allocated(5);
        AllocatedSection extra = allocated(-1);
        when(train.getAllocatedSectionList()).thenReturn(List.of(line, points, extra, platform));
        Section ahead = line.getSection();
        when(train.getLastAllocatedSection()).thenReturn(ahead);
        when(train.getLastAllocatedSectionSeqNumber()).thenReturn(3);
        when(train.getEndBlockSectionSequenceNumber()).thenReturn(5);
        when(train.isAllocationReversed()).thenReturn(true);
        DeadlockCheck.Route route = new DeadlockCheck.Route("Long", List.of(List.of()), true, 900);
        assertEquals(List.of(platform.getSection(), points.getSection(), line.getSection(), extra.getSection()),
                avoidance.positionOf(train, route).getHeld(), "as it came in");
        when(points.getAllocationNumber()).thenReturn(6);
        when(line.getAllocationNumber()).thenReturn(7);
        assertEquals(List.of(line.getSection(), points.getSection(), platform.getSection(), extra.getSection()),
                avoidance.positionOf(train, route).getHeld(), "given the way back");
    }

    private static AllocatedSection allocated(int number) {
        AllocatedSection as = mock(AllocatedSection.class);
        Section s = mock(Section.class);
        when(as.getSection()).thenReturn(s);
        when(as.getAllocationNumber()).thenReturn(number);
        return as;
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        dispatcher = mock(DispatcherFrame.class);
        avoidance = new DeadlockAvoidance(dispatcher, new HashMap<>(), 1000);
        Block platform = mock(Block.class);
        Section start = mock(Section.class);
        when(start.containsBlock(platform)).thenReturn(true);
        when(start.getActualLength()).thenReturn(1219);
        Section end = mock(Section.class);
        when(end.getActualLength()).thenReturn(914);
        Transit transit = mock(Transit.class);
        when(transit.getSectionListBySeq(1)).thenReturn(new java.util.ArrayList<>(List.of(start)));
        engineer = mock(AutoActiveTrain.AutoEngineer.class);
        AutoActiveTrain driver = mock(AutoActiveTrain.class);
        when(driver.getAutoEngineer()).thenReturn(engineer);
        train = mock(ActiveTrain.class);
        when(train.getTransit()).thenReturn(transit);
        when(train.getStartBlock()).thenReturn(platform);
        when(train.getStartBlockSectionSequenceNumber()).thenReturn(1);
        when(train.getEndBlockSection()).thenReturn(end);
        when(train.getAutoRun()).thenReturn(true);
        when(train.getMode()).thenReturn(ActiveTrain.AUTOMATIC);
        when(train.getAutoActiveTrain()).thenReturn(driver);
        when(train.getMaxTrainLengthMM()).thenReturn(300L);
        when(train.isTransitReversed()).thenReturn(true);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
