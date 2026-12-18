package jmri.jmrit.dispatcher;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.List;

import jmri.InstanceManager;
import jmri.Section;
import jmri.Transit;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

/**
 * The Dispatcher window's table of allocation requests, drawn while the auto
 * allocator removes and disposes a request on its own thread.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class AllocationRequestTableTest {

    private DispatcherFrame d;

    @SuppressWarnings("unchecked")
    private List<AllocationRequest> requests() throws ReflectiveOperationException {
        Field f = DispatcherFrame.class.getDeclaredField("allocationRequests");
        f.setAccessible(true);
        return (List<AllocationRequest>) f.get(d);
    }

    private javax.swing.table.TableModel model() throws ReflectiveOperationException {
        Field f = DispatcherFrame.class.getDeclaredField("allocationRequestTableModel");
        f.setAccessible(true);
        return (javax.swing.table.TableModel) f.get(d);
    }

    @Test
    public void testARequestDisposedWhileItsRowIsDrawn() throws Exception {
        ActiveTrain train = mock(ActiveTrain.class);
        when(train.getTrainName()).thenReturn("Train");
        when(train.getTransit()).thenReturn(mock(Transit.class));
        Section section = mock(Section.class);
        when(section.getState()).thenReturn(Section.FREE);
        AllocationRequest ar = new AllocationRequest(section, 1, Section.FORWARD, train);
        requests().add(ar);
        javax.swing.table.TableModel model = model();
        Assertions.assertEquals("Train", ThreadingUtil.runOnGUIwithReturn(() -> model.getValueAt(0, 2)));

        // the allocator has disposed it, and not yet taken it out of the list, as the row is drawn
        ar.dispose();
        for (int c = 0; c < model.getColumnCount(); c++) {
            int col = c;
            Assertions.assertDoesNotThrow(() -> ThreadingUtil.runOnGUIwithReturn(() -> model.getValueAt(0, col)),
                    "column " + col);
        }
        requests().remove(ar);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        d = InstanceManager.getDefault(DispatcherFrame.class);
    }

    @AfterEach
    public void tearDown() {
        if (d != null) {
            JUnitUtil.dispose(d);
        }
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }
}
