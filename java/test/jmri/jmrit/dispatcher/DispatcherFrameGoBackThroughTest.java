package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import jmri.Block;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Path;
import jmri.Section;
import jmri.Transit;
import jmri.TransitSection;
import jmri.implementation.DefaultSection;
import jmri.implementation.DefaultTransit;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

/**
 * A train that reverses at the end of its Transit while its tail is still in
 * the Section it came through goes back through that Section, which it still
 * holds, and on to the Section before it.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class DispatcherFrameGoBackThroughTest {

    private LayoutEditor le;
    private DispatcherFrame d;
    private final List<Section> sections = new ArrayList<>();
    private final List<Block> blocks = new ArrayList<>();
    private ActiveTrain at;

    private AllocatedSection allocate(int seq, int direction) {
        AllocationRequest ar = new AllocationRequest(sections.get(seq - 1), seq, direction, at);
        return d.allocateSection(ar, null);
    }

    @Test
    public void testReversingTrainGoesBackThroughTheSectionItHolds() throws JmriException {
        blocks.get(0).setState(Block.OCCUPIED);
        assertNotNull(allocate(1, Section.FORWARD));
        assertNotNull(allocate(2, Section.FORWARD));
        AllocatedSection second = at.getAllocatedSectionList().get(1);
        assertNotNull(allocate(3, Section.FORWARD));
        // the train runs on into the last Section; it is long, so its tail stays in Section 2
        blocks.get(1).setState(Block.OCCUPIED);
        blocks.get(2).setState(Block.OCCUPIED);
        blocks.get(0).setState(Block.UNOCCUPIED);
        assertTrue(at.isAllocationReversed(), "it reverses at the end");
        assertSame(sections.get(1), at.getNextSectionToAllocate(), "going back, Section 2 is next");
        assertEquals(2, at.getNextSectionSeqNumber());

        // it has stopped and reversed (AutoActiveTrain's END_REVERSAL)
        at.setTransitReversed(true);
        at.reverseAllAllocatedSections();
        at.holdAllocation(false);

        AllocatedSection through = allocate(2, Section.REVERSE);
        assertSame(second, through, "it goes back through the allocation it holds");
        assertSame(sections.get(0), at.getNextSectionToAllocate(), "and Section 1 is next");
        assertEquals(1, at.getNextSectionSeqNumber());
        assertEquals(Section.REVERSE, sections.get(1).getState());
        assertSame(sections.get(0), second.getNextSection());
        assertEquals(1, second.getNextSectionSequence());
        assertEquals(3, at.getAllocatedSectionList().size(), "no second allocation of Section 2");
        AllocatedSection third = at.getAllocatedSectionList().get(2);
        assertTrue(third.getAllocationNumber() < second.getAllocationNumber(),
                "Section 3, now behind the train, is released before Section 2");
    }

    @Test
    public void testAnotherTrainsSectionIsStillNotAllocated() throws JmriException {
        blocks.get(0).setState(Block.OCCUPIED);
        assertNotNull(allocate(1, Section.FORWARD));
        ActiveTrain other = new ActiveTrain(at.getTransit(), "Other", ActiveTrain.USER);
        other.setDispatcher(d);
        AllocationRequest ar = new AllocationRequest(sections.get(0), 1, Section.FORWARD, other);
        assertEquals(null, d.allocateSection(ar, null), "a Section another train holds is not allocated");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        le = new LayoutEditor("Go Back Through Test");
        d = InstanceManager.getDefault(DispatcherFrame.class);
        d.setAutoAllocate(false);
        d.setUseConnectivity(false);

        Transit transit = new DefaultTransit("TT1");
        for (int i = 1; i <= 3; i++) {
            Block b = new Block("IB" + i, "Block " + i);
            b.setState(Block.UNOCCUPIED);
            blocks.add(b);
            Section s = new DefaultSection("TS" + i);
            s.addBlock(b);
            sections.add(s);
            transit.addTransitSection(new TransitSection(s, i, Section.FORWARD));
        }
        for (int i = 0; i < 2; i++) {
            blocks.get(i).addPath(new Path(blocks.get(i + 1), Path.NONE, Path.NONE));
            blocks.get(i + 1).addPath(new Path(blocks.get(i), Path.NONE, Path.NONE));
        }
        at = new ActiveTrain(transit, "Train", ActiveTrain.USER);
        at.setDispatcher(d);
        at.setStartBlock(blocks.get(0));
        at.setStartBlockSectionSequenceNumber(1);
        at.setEndBlock(blocks.get(2));
        at.setEndBlockSection(sections.get(2));
        at.setEndBlockSectionSequenceNumber(3);
        at.setReverseAtEnd(true);
        at.setStarted();
        at.initializeFirstAllocation();
    }

    @AfterEach
    public void tearDown() {
        if (d != null) {
            JUnitUtil.dispose(d);
        }
        if (le != null) {
            JUnitUtil.dispose(le);
        }
        JUnitUtil.clearShutDownManager();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
