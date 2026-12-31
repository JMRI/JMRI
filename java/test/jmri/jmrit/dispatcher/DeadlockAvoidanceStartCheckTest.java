package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jmri.Section;
import jmri.Transit;
import jmri.TransitSection;
import jmri.implementation.DefaultTransit;
import jmri.jmrit.dispatcher.DeadlockCheck.Result;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests the warning {@link DeadlockAvoidance} gives when a train is started:
 * that the trains can't all run their Transits only when its check found so,
 * and that it couldn't tell when the check gave up.
 * <p>
 * Two trains booked head on over a single line A1, S1, S2, S3, B1: E from A1
 * to B1, W from B1 to A1, each ending where the other stands. Either can move
 * on to S2, where it can stop, but neither can ever reach its end.
 */
public class DeadlockAvoidanceStartCheckTest {

    private DispatcherFrame df;
    private final List<ActiveTrain> trains = new ArrayList<>();
    private final Map<ActiveTrain, List<AllocatedSection>> allocated = new HashMap<>();
    private final List<Section> places = new ArrayList<>();
    private ActiveTrain e;

    private Section section(String name, boolean place) {
        Section s = mock(Section.class);
        when(s.getSystemName()).thenReturn("IY" + name);
        when(s.getDisplayName()).thenReturn(name);
        when(s.getDisplayName(any())).thenReturn(name);
        when(s.getState()).thenReturn(Section.FREE);
        when(s.getBlockList()).thenReturn(new ArrayList<>());
        when(s.getActualLength()).thenReturn(1000);
        when(s.getOccupancy()).thenReturn(Section.UNOCCUPIED);
        if (place) {
            places.add(s);
        }
        return s;
    }

    private ActiveTrain train(String name, Transit transit, Section start) {
        ActiveTrain at = mock(ActiveTrain.class);
        when(at.getTrainName()).thenReturn(name);
        when(at.getTransit()).thenReturn(transit);
        when(at.getMode()).thenReturn(ActiveTrain.AUTOMATIC);
        when(at.getAllocateMethod()).thenReturn(ActiveTrain.ALLOCATE_AS_FAR_AS_IT_CAN);
        when(at.getSignalType()).thenReturn(DispatcherFrame.SECTIONSALLOCATED);
        when(at.getStarted()).thenReturn(true);
        when(at.getPriority()).thenReturn(5);
        when(at.getStartBlockSectionSequenceNumber()).thenReturn(1);
        when(at.getEndBlockSectionSequenceNumber()).thenReturn(5);
        when(at.getAllocationDirectionFromSectionAndSeq(any(), anyInt())).thenAnswer(invocation ->
                transit.getDirectionFromSectionAndSeq(invocation.getArgument(0), invocation.getArgument(1)));
        AllocatedSection as = mock(AllocatedSection.class);
        when(as.getActiveTrain()).thenReturn(at);
        when(as.getSection()).thenReturn(start);
        when(as.getSequence()).thenReturn(1);
        allocated.put(at, new ArrayList<>(List.of(as)));
        when(at.getAllocatedSectionList()).thenAnswer(invocation -> new ArrayList<>(allocated.get(at)));
        when(at.getLastAllocatedSection()).thenReturn(start);
        when(at.getLastAllocatedSectionSeqNumber()).thenReturn(1);
        AutoActiveTrain aat = mock(AutoActiveTrain.class);
        when(aat.getAutoEngineer()).thenReturn(mock(AutoActiveTrain.AutoEngineer.class));
        when(aat.canStopIn(any(), anyInt())).thenAnswer(invocation -> places.contains(invocation.getArgument(0)));
        when(at.getAutoActiveTrain()).thenReturn(aat);
        trains.add(at);
        return at;
    }

    @Test
    public void testTrainsThatCantAllRunAreNamed() {
        DeadlockAvoidance avoidance = new DeadlockAvoidance(df, new HashMap<>(), DeadlockCheck.DEFAULT_BUDGET);
        assertEquals(Result.UNSAFE, avoidance.checkNow(e));
        JUnitAppender.assertWarnMessageStartsWith("With E started, the trains [E, W] can't all run their Transits");
    }

    @Test
    public void testACheckThatGivesUpDoesNotSayTheyCantRun() {
        // with room for one arrangement the search gives up at the first move
        DeadlockAvoidance avoidance = new DeadlockAvoidance(df, new HashMap<>(), 1);
        assertEquals(Result.GAVE_UP, avoidance.checkNow(e));
        JUnitAppender.assertWarnMessageStartsWith(
                "With E started, Prevent Deadlock can't check whether the trains [E, W] can all run their Transits");
    }

    /** Each has been given the half of the loop ahead of it, so none of it is free; but they follow each other round. */
    @Test
    public void testTrainsThatHoldAWholeLoopBetweenThemCanRun() {
        trains.clear();
        List<Section> loop = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            loop.add(section("L" + i, true));
        }
        ActiveTrain first = roundTheLoop("First", loop, 0);
        ActiveTrain second = roundTheLoop("Second", loop, 3);
        when(first.getAutoActiveTrain().getAutoEngineer().isStopped()).thenReturn(false);
        when(second.getAutoActiveTrain().getAutoEngineer().isStopped()).thenReturn(true); // it has yet to set off
        DeadlockAvoidance avoidance = new DeadlockAvoidance(df, new HashMap<>(), DeadlockCheck.DEFAULT_BUDGET);
        assertEquals(Result.SAFE, avoidance.checkNow(second));
    }

    private ActiveTrain roundTheLoop(String name, List<Section> loop, int from) {
        Transit round = new DefaultTransit("Round from " + name);
        for (int i = 0; i <= loop.size(); i++) {
            round.addTransitSection(new TransitSection(loop.get((from + i) % loop.size()), i + 1, Section.FORWARD));
        }
        ActiveTrain at = train(name, round, loop.get(from));
        when(at.getEndBlockSectionSequenceNumber()).thenReturn(loop.size() + 1);
        when(at.getResetWhenDone()).thenReturn(true);
        when(at.getAutoRun()).thenReturn(true);
        when(at.getMaxTrainLengthMM()).thenReturn(600L);
        for (int i = 1; i < 3; i++) {
            AllocatedSection as = mock(AllocatedSection.class);
            Section s = loop.get(from + i);
            when(as.getActiveTrain()).thenReturn(at);
            when(as.getSection()).thenReturn(s);
            when(as.getSequence()).thenReturn(i + 1);
            when(as.getAllocationNumber()).thenReturn(i);
            allocated.get(at).add(as);
        }
        Section last = loop.get(from + 2);
        when(at.getLastAllocatedSection()).thenReturn(last);
        when(at.getLastAllocatedSectionSeqNumber()).thenReturn(3);
        return at;
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        Section a1 = section("A1", true);
        Section s1 = section("S1", false);
        Section s2 = section("S2", true);
        Section s3 = section("S3", false);
        Section b1 = section("B1", true);
        Transit east = new DefaultTransit("East");
        east.addTransitSection(new TransitSection(a1, 1, Section.FORWARD));
        east.addTransitSection(new TransitSection(s1, 2, Section.FORWARD));
        east.addTransitSection(new TransitSection(s2, 3, Section.FORWARD));
        east.addTransitSection(new TransitSection(s3, 4, Section.FORWARD));
        east.addTransitSection(new TransitSection(b1, 5, Section.FORWARD));
        Transit west = new DefaultTransit("West");
        west.addTransitSection(new TransitSection(b1, 1, Section.REVERSE));
        west.addTransitSection(new TransitSection(s3, 2, Section.REVERSE));
        west.addTransitSection(new TransitSection(s2, 3, Section.REVERSE));
        west.addTransitSection(new TransitSection(s1, 4, Section.REVERSE));
        west.addTransitSection(new TransitSection(a1, 5, Section.REVERSE));

        df = mock(DispatcherFrame.class);
        when(df.getPreventDeadlock()).thenReturn(true);
        when(df.getActiveTrainsList()).thenReturn(trains);
        e = train("E", east, a1);
        train("W", west, b1);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
