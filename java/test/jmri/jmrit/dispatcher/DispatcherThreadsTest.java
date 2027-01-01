package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.SectionManager;
import jmri.Transit;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Dispatcher's trains and allocated Sections are changed on more than one
 * thread: the layout thread's, and the Auto Allocator's.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class DispatcherThreadsTest {

    private static final int ROUNDS = 200;

    private LayoutEditor le;
    private DispatcherFrame d;

    /** Two trains ask for a Section on two threads at the same moment. */
    @Test
    public void testOnlyOneTrainGetsASection() throws InterruptedException {
        List<Section> sections = new ArrayList<>();
        for (int i = 0; i < ROUNDS; i++) {
            Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("Section " + i);
            Block b = new Block("IB" + (i + 1), "Block " + i);
            b.setState(Block.UNOCCUPIED);
            s.addBlock(b);
            sections.add(s);
        }
        AtomicInteger given = new AtomicInteger();
        CyclicBarrier together = new CyclicBarrier(2);
        onTwoThreads(thread -> {
            ActiveTrain at = train("Train " + thread);
            for (Section s : sections) {
                AllocationRequest ar = new AllocationRequest(s, 1, Section.FORWARD, at);
                together.await();
                if (d.allocateSection(ar, null) != null) {
                    given.incrementAndGet();
                }
            }
        });
        assertEquals(ROUNDS, d.getAllocatedSectionsList().size(), "each allocated once");
        assertEquals(ROUNDS, given.get());
    }

    /** The tables are drawn while Sections are let go of. */
    @Test
    public void testTableIsDrawnWhileSectionsAreReleased() throws InterruptedException {
        DispatcherFrame.AllocatedSectionTableModel model = d.new AllocatedSectionTableModel();
        ActiveTrain at = train("Train");
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("Section");
        Block b = new Block("IB1", "Block");
        b.setState(Block.UNOCCUPIED);
        s.addBlock(b);
        Block elsewhere = new Block("IB2");
        AllocatedSection as = new AllocatedSection(s, at, 1, null, 0);
        onTwoThreads(thread -> {
            for (int i = 0; i < ROUNDS * 100; i++) {
                if (thread == 0) {
                    d.allocatedSections.add(as);
                    d.allocatedSections.remove(as);
                } else {
                    model.getValueAt(0, DispatcherFrame.AllocatedSectionTableModel.TRANSIT_COLUMN);
                    d.blockAllocatedToAnotherTrain(elsewhere, at);
                }
            }
        });
        assertEquals(0, d.allocatedSections.size());
    }

    private interface Work {
        void run(int thread) throws Exception;
    }

    private void onTwoThreads(Work work) throws InterruptedException {
        AtomicReference<Throwable> wrong = new AtomicReference<>();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            int n = i;
            Thread t = new Thread(() -> {
                try {
                    work.run(n);
                } catch (Exception | Error ex) {
                    wrong.compareAndSet(null, ex);
                }
            }, "dispatcher threads test " + i);
            t.setDaemon(true);
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) {
            t.join(60000);
        }
        assertNull(wrong.get(), () -> "a thread failed: " + wrong.get());
    }

    private static ActiveTrain train(String name) {
        ActiveTrain at = mock(ActiveTrain.class);
        when(at.getTrainName()).thenReturn(name);
        when(at.getActiveTrainName()).thenReturn(name);
        when(at.getNextTrain()).thenReturn("");
        when(at.getTransit()).thenReturn(mock(Transit.class));
        return at;
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initSectionManager();
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        le = new LayoutEditor("Dispatcher Threads Test");
        d = InstanceManager.getDefault(DispatcherFrame.class);
        d.setAutoAllocate(true); // no dialogs
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.dispose(d);
        JUnitUtil.dispose(le);
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }
}
