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
 * Tests that {@link AutoAllocate}, allocating by safe Sections, treats a
 * Section that is not for the train's type as unavailable, so a train is not
 * given a Section it could not get beyond.
 * <p>
 * The layout is S1 - T - (L1 or L2), where S1 and both roads are safe
 * Sections. Train A, a local freight, is in S1 and asks for T. L1, the
 * primary road, is not for local freight.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AutoAllocateSafeSectionsNotForTest {

    private DispatcherFrame df;
    private AutoAllocate aa;
    private Thread allocator;
    private final List<ActiveTrain> trains = new ArrayList<>();
    private final List<AllocationRequest> requests = new ArrayList<>();
    private final Map<Section, Integer> occupancy = new HashMap<>();
    private final AtomicInteger scansDone = new AtomicInteger();
    private Section s1, t, l1, l2;
    private ActiveTrain a;

    private Section section(String name) {
        Section s = mock(Section.class);
        when(s.getSystemName()).thenReturn("IY" + name);
        when(s.getDisplayName()).thenReturn(name);
        when(s.getDisplayName(any())).thenReturn(name);
        when(s.getState()).thenReturn(Section.FREE);
        occupancy.put(s, Section.UNOCCUPIED);
        when(s.getOccupancy()).thenAnswer(invocation -> occupancy.get(s));
        return s;
    }

    private AllocationRequest request(Section s, int seq) {
        String name = s.getDisplayName();
        AllocationRequest ar = mock(AllocationRequest.class);
        when(ar.getActiveTrain()).thenReturn(a);
        when(ar.getSection()).thenReturn(s);
        when(ar.getSectionName()).thenReturn(name);
        when(ar.getSectionSeqNumber()).thenReturn(seq);
        when(ar.getSectionDirection()).thenReturn(Section.FORWARD);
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

    @Test
    public void testNotGivenTWhenTheOnlyFreeRoadIsNotForIt() {
        // L2 is taken and L1 is not for local freight: from T the train could go no further
        occupancy.put(l2, Section.OCCUPIED);
        AllocationRequest aToT = request(t, 2);
        scan(aToT);
        verify(df, never()).allocateSection(eq(aToT), any());
    }

    @Test
    public void testGivenTWhenTheAlternateIsFree() {
        // L1 is not for local freight but L2 is free: T is given
        AllocationRequest aToT = request(t, 2);
        scan(aToT);
        verify(df).allocateSection(aToT, null);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        s1 = section("S1");
        t = section("T");
        l1 = section("L1");
        l2 = section("L2");
        when(l1.getProperty(SectionTrainTypes.PROPERTY)).thenReturn(String.valueOf(ActiveTrain.LOCAL_FREIGHT));
        Transit east = new DefaultTransit("East");
        east.addTransitSection(new TransitSection(s1, 1, Section.FORWARD, false, true, "", 0.0f, 0.0f));
        east.addTransitSection(new TransitSection(t, 2, Section.FORWARD));
        east.addTransitSection(new TransitSection(l1, 3, Section.FORWARD, false, true, "", 0.0f, 0.0f));
        east.addTransitSection(new TransitSection(l2, 3, Section.FORWARD, true, true, "", 0.0f, 0.0f));

        df = mock(DispatcherFrame.class);
        when(df.getActiveTrainsList()).thenReturn(trains);
        when(df.getAllocatedSectionsList()).thenReturn(new ArrayList<>());
        doAnswer(invocation -> {
            scansDone.incrementAndGet();
            return null;
        }).when(df).checkAutoRelease();
        InstanceManager.setDefault(DispatcherFrame.class, df);

        a = mock(ActiveTrain.class);
        when(a.getTrainName()).thenReturn("A");
        when(a.getTrainType()).thenReturn(ActiveTrain.LOCAL_FREIGHT);
        when(a.getTrainTypeText()).thenReturn("LOCAL_FREIGHT");
        when(a.getTransit()).thenReturn(east);
        when(a.getMode()).thenReturn(ActiveTrain.AUTOMATIC);
        when(a.getAllocateMethod()).thenReturn(ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS);
        when(a.getSignalType()).thenReturn(DispatcherFrame.SECTIONSALLOCATED);
        when(a.getStarted()).thenReturn(true);
        when(a.getAllocationDirectionFromSectionAndSeq(any(), anyInt())).thenAnswer(invocation ->
                east.getDirectionFromSectionAndSeq(invocation.getArgument(0), invocation.getArgument(1)));
        // A is in S1, a safe Section, and has been given it
        occupancy.put(s1, Section.OCCUPIED);
        when(a.getLastAllocatedSection()).thenReturn(s1);
        when(a.getLastAllocatedSectionSeqNumber()).thenReturn(1);
        AllocatedSection inS1 = mock(AllocatedSection.class);
        when(inS1.getActiveTrain()).thenReturn(a);
        when(inS1.getSection()).thenReturn(s1);
        when(inS1.getSequence()).thenReturn(1);
        when(inS1.getNextSection()).thenReturn(t);
        List<AllocatedSection> given = new ArrayList<>();
        given.add(inS1);
        when(a.getAllocatedSectionList()).thenAnswer(invocation -> new ArrayList<>(given));
        trains.add(a);

        aa = new AutoAllocate(df, requests);
        allocator = ThreadingUtil.newThread(aa, "AutoAllocateSafeSectionsNotForTest");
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
