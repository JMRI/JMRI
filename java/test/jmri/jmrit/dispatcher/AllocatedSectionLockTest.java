package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.implementation.DefaultSection;
import jmri.implementation.DefaultTransit;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * An Allocated Section whose Section changes tells the train without holding
 * its own lock. The train can be busy on another thread, holding its lock, and
 * ask then about its Allocated Sections: each thread would wait for the other
 * for good.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AllocatedSectionLockTest {

    /** An auto train without signals, which still locks itself to set one up. */
    private static class NoSignalsTrain extends AutoActiveTrain {

        NoSignalsTrain(ActiveTrain at) {
            super(at);
        }

        @Override
        protected synchronized void setupNewCurrentSignal(AllocatedSection as, boolean forceSpeedChange) {
            // no signals in this test
        }
    }

    private DispatcherFrame dispatcher;
    private ActiveTrain at;
    private AutoActiveTrain aat;
    private Block b1;
    private Block b2;
    private Section section;
    private AllocatedSection as;

    @Test
    public void testFirstSectionAllocatedWhileTheTrainIsBusy() {
        at.setStartBlock(b1);
        allocateWhileTheTrainIsBusy();
        assertSame(as, aat.getCurrentAllocatedSection(), "the train is in its first Section");
        assertSame(b2, aat.getNextBlock());
    }

    @Test
    public void testSectionTheTrainIsInAllocatedWhileItIsBusy() throws ReflectiveOperationException {
        when(dispatcher.onlyThisTrain(any(), any())).thenReturn("for the test");
        b1.setState(Block.OCCUPIED);
        setField("_initialized", true);
        setField("_nextSection", section);
        setField("_currentBlock", new Block("IB0"));
        setField("_nextBlock", b1);
        allocateWhileTheTrainIsBusy();
        assertSame(as, aat.getCurrentAllocatedSection(), "the train is in the Section");
        assertSame(b1, aat.getCurrentBlock());
    }

    /**
     * Give the Section its direction, as when it is allocated, while the
     * train's lock is held here, and ask about the Allocated Section meanwhile.
     */
    private void allocateWhileTheTrainIsBusy() {
        as = new AllocatedSection(section, at, 1, null, 0);
        Thread allocating = ThreadingUtil.newThread(() -> section.setState(Section.FORWARD), "allocating");
        Thread asking = ThreadingUtil.newThread(() -> as.isInActiveBlockList(b1), "asking");
        boolean answered;
        synchronized (aat) {
            allocating.start();
            JUnitUtil.waitFor(() -> allocating.getState() == Thread.State.BLOCKED, "the train's lock is waited for");
            asking.start();
            answered = JUnitUtil.waitFor(() -> !asking.isAlive());
        }
        JUnitUtil.waitFor(() -> !allocating.isAlive() && !asking.isAlive(), "both done");
        assertTrue(answered, "the Allocated Section can be asked while the train is waited for");
        assertFalse(as.isInActiveBlockList(b1));
    }

    private void setField(String name, Object value) throws ReflectiveOperationException {
        Field f = AutoActiveTrain.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(aat, value);
    }

    @BeforeEach
    public void setUp() throws ReflectiveOperationException {
        JUnitUtil.setUp();
        dispatcher = mock(DispatcherFrame.class);
        when(dispatcher.getAutoAllocate()).thenReturn(true);
        InstanceManager.setDefault(DispatcherFrame.class, dispatcher);
        at = new ActiveTrain(new DefaultTransit("TT1"), "Train", ActiveTrain.USER);
        at.setDispatcher(dispatcher);
        aat = new NoSignalsTrain(at);
        setField("_dispatcher", dispatcher);
        b1 = new Block("IB1", "B1");
        b2 = new Block("IB2", "B2");
        section = new DefaultSection("TS1");
        for (Block b : new Block[]{b1, b2}) {
            b.setState(Block.UNOCCUPIED);
            section.addBlock(b);
        }
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.waitFor(() -> at.isBlockStateChangeQueueIdle(), "Block changes handled");
        as.dispose();
        at.dispose();
        JUnitUtil.tearDown();
    }
}
