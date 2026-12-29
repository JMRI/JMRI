package jmri.jmrit.dispatcher;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import jmri.InstanceManager;
import jmri.Section;
import jmri.Transit;
import jmri.TransitSection;
import jmri.implementation.DefaultTransit;
import jmri.jmrit.dispatcher.TaskAllocateRelease.TaskAction;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Tests that {@link AutoAllocate}, allocating by safe Sections, lets a train
 * go on through its own Sections: one it still holds from before it turned
 * round, and its own tail ahead of it round a loop. A Section another train
 * holds still stops it.
 * <p>
 * The Transit is S1 - A - B - C, where S1 and C are safe Sections.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AutoAllocateOwnSectionsTest {

    private DispatcherFrame df;
    private AutoAllocate aa;
    private Thread allocator;
    private final List<ActiveTrain> trains = new ArrayList<>();
    private final List<AllocationRequest> requests = new ArrayList<>();
    private final Map<Section, Integer> occupancy = new HashMap<>();
    private final Map<Section, Integer> states = new HashMap<>();
    private final AtomicInteger scansDone = new AtomicInteger();
    private final List<AllocatedSection> given = new ArrayList<>();
    private Section s1, a, b, c;
    private Transit transit;
    private ActiveTrain train;

    private Section section(String name) {
        Section s = mock(Section.class);
        when(s.getSystemName()).thenReturn("IY" + name);
        when(s.getDisplayName()).thenReturn(name);
        when(s.getDisplayName(any())).thenReturn(name);
        states.put(s, Section.FREE);
        when(s.getState()).thenAnswer(invocation -> states.get(s));
        occupancy.put(s, Section.UNOCCUPIED);
        when(s.getOccupancy()).thenAnswer(invocation -> occupancy.get(s));
        return s;
    }

    private AllocatedSection give(ActiveTrain to, Section s, int seq) {
        AllocatedSection as = mock(AllocatedSection.class);
        when(as.getActiveTrain()).thenReturn(to);
        when(as.getSection()).thenReturn(s);
        when(as.getSequence()).thenReturn(seq);
        states.put(s, Section.FORWARD);
        return as;
    }

    private AllocationRequest request(Section s, int seq, int direction) {
        String name = s.getDisplayName();
        AllocationRequest ar = mock(AllocationRequest.class);
        when(ar.getActiveTrain()).thenReturn(train);
        when(ar.getSection()).thenReturn(s);
        when(ar.getSectionName()).thenReturn(name);
        when(ar.getSectionSeqNumber()).thenReturn(seq);
        when(ar.getSectionDirection()).thenReturn(direction);
        return ar;
    }

    private void scan(AllocationRequest ar) {
        requests.clear();
        requests.add(ar);
        int done = scansDone.get();
        aa.scanAllocationRequests(new TaskAllocateRelease(TaskAction.SCAN_REQUESTS));
        aa.scanAllocationRequests(new TaskAllocateRelease(TaskAction.AUTO_RELEASE));
        JUnitUtil.waitFor(() -> scansDone.get() > done, "scan done");
    }

    /** The train is in S1, at the start of the Transit, and has been given it. */
    private void inS1() {
        occupancy.put(s1, Section.OCCUPIED);
        given.add(give(train, s1, 1));
        when(train.getLastAllocatedSection()).thenReturn(s1);
        when(train.getLastAllocatedSectionSeqNumber()).thenReturn(1);
    }

    @Test
    public void testOwnTailAheadRoundALoop() {
        inS1();
        AllocatedSection tail = give(train, b, 3);
        given.add(tail);
        occupancy.put(b, Section.OCCUPIED);
        when(train.holds(b)).thenReturn(true);
        AllocationRequest toA = request(a, 2, Section.FORWARD);
        scan(toA);
        verify(df).allocateSection(toA, null);
    }

    @Test
    public void testAnotherTrainAheadStillStopsIt() {
        inS1();
        ActiveTrain other = mock(ActiveTrain.class);
        when(other.getTrainName()).thenReturn("Other");
        AllocatedSection theirs = give(other, b, 3);
        when(other.getAllocatedSectionList()).thenReturn(new ArrayList<>(List.of(theirs)));
        trains.add(other);
        occupancy.put(b, Section.OCCUPIED);
        AllocationRequest toA = request(a, 2, Section.FORWARD);
        scan(toA);
        verify(df, never()).allocateSection(eq(toA), any());
    }

    @Test
    public void testGoesBackThroughTheSectionItHolds() {
        // the train came S1 - A - B - C, reversed in C with its tail in B, and asks for B
        AllocatedSection inB = give(train, b, 3);
        AllocatedSection inC = give(train, c, 4);
        given.add(inB);
        given.add(inC);
        occupancy.put(b, Section.OCCUPIED);
        occupancy.put(c, Section.OCCUPIED);
        when(train.getLastAllocatedSection()).thenReturn(c);
        when(train.getLastAllocatedSectionSeqNumber()).thenReturn(4);
        when(train.isTransitReversed()).thenReturn(true);
        when(train.isAllocationReversed()).thenReturn(true);
        when(train.holds(b)).thenReturn(true);
        when(train.holds(c)).thenReturn(true);
        when(train.getAllocationToGoBackThrough(b, 3)).thenReturn(inB);
        AllocationRequest toB = request(b, 3, Section.REVERSE);
        scan(toB);
        verify(df).allocateSection(toB, null);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        s1 = section("S1");
        a = section("A");
        b = section("B");
        c = section("C");
        transit = new DefaultTransit("Loop");
        transit.addTransitSection(new TransitSection(s1, 1, Section.FORWARD, false, true, "", 0.0f, 0.0f));
        transit.addTransitSection(new TransitSection(a, 2, Section.FORWARD));
        transit.addTransitSection(new TransitSection(b, 3, Section.FORWARD));
        transit.addTransitSection(new TransitSection(c, 4, Section.FORWARD, false, true, "", 0.0f, 0.0f));

        df = mock(DispatcherFrame.class);
        when(df.getActiveTrainsList()).thenReturn(trains);
        when(df.getAllocatedSectionsList()).thenReturn(new ArrayList<>());
        doAnswer(invocation -> {
            scansDone.incrementAndGet();
            return null;
        }).when(df).checkAutoRelease();
        InstanceManager.setDefault(DispatcherFrame.class, df);

        train = mock(ActiveTrain.class);
        when(train.getTrainName()).thenReturn("Train");
        when(train.getTrainTypeText()).thenReturn("NONE");
        when(train.getTransit()).thenReturn(transit);
        when(train.getMode()).thenReturn(ActiveTrain.AUTOMATIC);
        when(train.getAllocateMethod()).thenReturn(ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS);
        when(train.getSignalType()).thenReturn(DispatcherFrame.SECTIONSALLOCATED);
        when(train.getStarted()).thenReturn(true);
        when(train.getAllocationDirectionFromSectionAndSeq(any(), anyInt())).thenAnswer(invocation ->
                transit.getDirectionFromSectionAndSeq(invocation.getArgument(0), invocation.getArgument(1)));
        when(train.getAllocatedSectionList()).thenAnswer(invocation -> new ArrayList<>(given));
        trains.add(train);

        aa = new AutoAllocate(df, requests);
        allocator = ThreadingUtil.newThread(aa, "AutoAllocateOwnSectionsTest");
        allocator.start();
    }

    @AfterEach
    public void tearDown() throws InterruptedException {
        aa.setAbort();
        allocator.join(10000);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

}
