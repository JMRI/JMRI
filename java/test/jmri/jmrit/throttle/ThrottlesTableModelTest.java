package jmri.jmrit.throttle;

import java.util.ArrayList;
import java.util.List;

import javax.swing.event.TableModelEvent;

import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.jmrit.throttle.interfaces.ThrottleControllerUI;
import jmri.jmrit.throttle.interfaces.ThrottleControllersUIContainer;
import jmri.jmrit.throttle.list.ThrottlesTableModel;
import jmri.util.JUnitUtil;

import org.junit.Assert;
import org.junit.jupiter.api.*;
import org.mockito.Mockito;

/**
 * Test simple functioning of ThrottlesTableModel
 *
 * @author Paul Bender Copyright (C) 2016
 */
public class ThrottlesTableModelTest {

    @Test
    public void testCtor() {
        ThrottlesTableModel panel = new ThrottlesTableModel();
        Assert.assertNotNull("exists", panel);
    }

    @Test
    public void testThrottleChangeUpdatesItsCellOnly() {
        // two windows: the first with throttles A and B, the second with C
        DccThrottle a = Mockito.mock(DccThrottle.class);
        DccThrottle b = Mockito.mock(DccThrottle.class);
        DccThrottle c = Mockito.mock(DccThrottle.class);
        ThrottleControllersUIContainer w0 = window(a, b);
        ThrottleControllersUIContainer w1 = window(c);
        ThrottleFrameManager tfm = Mockito.mock(ThrottleFrameManager.class);
        Mockito.when(tfm.getNbThrottleControllersContainers()).thenReturn(2);
        Mockito.when(tfm.getThrottleControllersContainerAt(0)).thenReturn(w0);
        Mockito.when(tfm.getThrottleControllersContainerAt(1)).thenReturn(w1);
        InstanceManager.setDefault(ThrottleFrameManager.class, tfm);

        ThrottlesTableModel model = new ThrottlesTableModel();
        List<TableModelEvent> events = new ArrayList<>();
        model.addTableModelListener(events::add);

        model.fireThrottleChanged(b);
        Assert.assertEquals("one event", 1, events.size());
        Assert.assertEquals("B's row", 1, events.get(0).getFirstRow());
        Assert.assertEquals("B's row only", 1, events.get(0).getLastRow());
        Assert.assertEquals("B's column", 0, events.get(0).getColumn());

        events.clear();
        model.fireThrottleChanged(c);
        Assert.assertEquals("C's cell", "0 0 1", events.get(0).getFirstRow() + " " + events.get(0).getLastRow()
            + " " + events.get(0).getColumn());

        events.clear();
        model.fireThrottleChanged(Mockito.mock(DccThrottle.class));
        Assert.assertEquals("a throttle not listed redraws all", TableModelEvent.ALL_COLUMNS, events.get(0).getColumn());
    }

    private static ThrottleControllersUIContainer window(DccThrottle... throttles) {
        ThrottleControllersUIContainer w = Mockito.mock(ThrottleControllersUIContainer.class);
        Mockito.when(w.getNbThrottlesControllers()).thenReturn(throttles.length);
        for (int i = 0; i < throttles.length; i++) {
            ThrottleControllerUI tc = Mockito.mock(ThrottleControllerUI.class);
            Mockito.when(tc.getThrottle()).thenReturn(throttles[i]);
            Mockito.when(w.getThrottleControllerAt(i)).thenReturn(tc);
        }
        return w;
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
