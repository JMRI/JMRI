package jmri.jmrit.dispatcher;

import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.Transit;
import jmri.TransitSection;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests that a train stopping by speed profile plans its stop over what is left
 * of its Section only when it knows where its head is: after its head entered
 * the Block it is in. A train that has stood in that Block since, such as at a
 * signal at its far end, stops at once, or in the Blocks beyond if its Section
 * has any.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AutoActiveTrainStopAfterStandingTest {

    private AutoActiveTrain aat;
    private AutoActiveTrain.AutoEngineer engineer;
    private final Block here = new Block("IB1", "Here");
    private final Block before = new Block("IB2", "Before");

    private void setField(String name, Object value) throws ReflectiveOperationException {
        Field f = AutoActiveTrain.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(aat, value);
    }

    private void stopBySpeedProfile() throws ReflectiveOperationException {
        Method m = AutoActiveTrain.class.getDeclaredMethod("setTargetSpeedState", int.class, boolean.class);
        m.setAccessible(true);
        m.invoke(aat, AutoActiveTrain.STOP_SPEED, true);
    }

    @Test
    public void testHeadJustEnteredItsBlockStopsOverWhatIsLeft() throws ReflectiveOperationException {
        stopBySpeedProfile();
        verify(engineer).setTargetSpeed(500.0f, 0.0f);
        verify(engineer, never()).setHalt(true);
    }

    @Test
    public void testMovedOffFromAStandInItsBlockStopsAtOnce() throws ReflectiveOperationException {
        when(engineer.isStopped()).thenReturn(true);
        aat.setTargetSpeed(0.45f);  // moves off, say from a signal at the far end of the Block
        when(engineer.isStopped()).thenReturn(false);
        stopBySpeedProfile();        // the signal goes back to stop
        verify(engineer).setHalt(true);
        verify(engineer).setTargetSpeed(0.0f);
        verify(engineer, never()).setTargetSpeed(anyFloat(), eq(0.0f));
    }

    @Test
    public void testMovedOffFromAStandStopsOverTheBlocksBeyond() throws ReflectiveOperationException {
        setField("_currentBlock", before);
        when(engineer.isStopped()).thenReturn(true);
        aat.setTargetSpeed(0.45f);  // moves off in the first Block of the Section
        when(engineer.isStopped()).thenReturn(false);
        stopBySpeedProfile();
        verify(engineer).setTargetSpeed(500.0f, 0.0f);
        verify(engineer, never()).setHalt(true);
    }

    @Test
    public void testStoodOnlyInAnEarlierBlockStopsOverWhatIsLeft() throws ReflectiveOperationException {
        setField("_currentBlock", before);
        when(engineer.isStopped()).thenReturn(true);
        aat.setTargetSpeed(0.45f);
        when(engineer.isStopped()).thenReturn(false);
        setField("_currentBlock", here);   // the head has since entered the next Block
        setField("_stoodIn", null);        // as handleBlockStateChange does when it does
        stopBySpeedProfile();
        verify(engineer).setTargetSpeed(500.0f, 0.0f);
        verify(engineer, never()).setHalt(true);
    }

    @BeforeEach
    public void setUp() throws ReflectiveOperationException {
        JUnitUtil.setUp();
        InstanceManager.setDefault(DispatcherFrame.class, mock(DispatcherFrame.class));
        Transit transit = new jmri.implementation.DefaultTransit("TT1");
        ActiveTrain at = new ActiveTrain(transit, "Train", ActiveTrain.USER);
        aat = new AutoActiveTrain(at);
        engineer = mock(AutoActiveTrain.AutoEngineer.class);

        // the head is in its Section's last Block, 500 mm long; the one before it is 300 mm
        here.setLength(500.0f);
        before.setLength(300.0f);
        Section section = mock(Section.class);
        when(section.containsBlock(here)).thenReturn(true);
        when(section.containsBlock(before)).thenReturn(true);
        TransitSection ts = mock(TransitSection.class);
        when(ts.getFwdStopPerCent()).thenReturn(1.0f);
        when(ts.getRevStopPerCent()).thenReturn(1.0f);
        AllocatedSection as = mock(AllocatedSection.class);
        when(as.getSection()).thenReturn(section);
        when(as.getTransitSection()).thenReturn(ts);
        when(as.getNextSection()).thenReturn(mock(Section.class));
        when(as.getLengthRemaining(here)).thenReturn(500.0f);
        when(as.getLengthRemaining(before)).thenReturn(800.0f);

        setField("_autoEngineer", engineer);
        setField("_currentAllocatedSection", as);
        setField("_currentBlock", here);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
