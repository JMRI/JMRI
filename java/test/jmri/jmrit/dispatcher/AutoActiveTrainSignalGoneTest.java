package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import jmri.InstanceManager;
import jmri.SignalAppearanceMap;
import jmri.SignalHead;
import jmri.SignalMast;
import jmri.SignalSystem;
import jmri.implementation.DefaultTransit;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A train sets its speed by a signal while another thread, on which it enters
 * its next Block, takes that signal away. Here the signal itself has it taken
 * away, as it is asked what it shows.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AutoActiveTrainSignalGoneTest {

    private DispatcherFrame dispatcher;
    private ActiveTrain at;
    private AutoActiveTrain aat;
    private AutoActiveTrain.AutoEngineer engineer;

    @Test
    public void testSignalHeadTakenAwayWhileItIsLookedAt() throws ReflectiveOperationException {
        SignalHead head = mock(SignalHead.class);
        when(head.getAppearance()).thenAnswer(i -> {
            call("removeCurrentSignal");
            return SignalHead.GREEN;
        });
        setField("_controllingSignal", head);
        call("setSpeedBySignalHead");
        assertEquals(ActiveTrain.RUNNING, at.getStatus(), "it goes by what the signal showed");
    }

    @Test
    public void testNoSignalHead() throws ReflectiveOperationException {
        int status = at.getStatus();
        call("setSpeedBySignalHead");
        assertEquals(status, at.getStatus(), "left as it was until it has its next signal");
    }

    @Test
    public void testSignalMastTakenAwayWhileItIsLookedAt() throws ReflectiveOperationException {
        SignalAppearanceMap map = mock(SignalAppearanceMap.class);
        when(map.getSpecificAppearance(SignalAppearanceMap.DANGER)).thenReturn("Stop");
        SignalSystem system = mock(SignalSystem.class);
        when(system.getProperty("Clear", "speed")).thenReturn("50");
        SignalMast mast = mock(SignalMast.class);
        when(mast.getAppearanceMap()).thenReturn(map);
        when(mast.getSignalSystem()).thenReturn(system);
        when(mast.getLit()).thenReturn(true);
        when(mast.getAspect()).thenAnswer(i -> {
            call("removeCurrentSignal");
            return "Clear";
        });
        setField("_controllingSignalMast", mast);
        call("setSpeedBySignalMast");
        assertEquals(ActiveTrain.RUNNING, at.getStatus(), "it goes by what the signal showed");
        verify(engineer).setTargetSpeed(0.5f);
    }

    private Object call(String method) throws ReflectiveOperationException {
        Method m = AutoActiveTrain.class.getDeclaredMethod(method);
        m.setAccessible(true);
        return m.invoke(aat);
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
        when(dispatcher.getMaximumLineSpeed()).thenReturn(100.0f);
        InstanceManager.setDefault(DispatcherFrame.class, dispatcher);
        at = new ActiveTrain(new DefaultTransit("TT1"), "Train", ActiveTrain.USER);
        at.setDispatcher(dispatcher);
        aat = new AutoActiveTrain(at);
        engineer = mock(AutoActiveTrain.AutoEngineer.class);
        setField("_autoEngineer", engineer);
        setField("_dispatcher", dispatcher);
    }

    @AfterEach
    public void tearDown() {
        at.dispose();
        JUnitUtil.tearDown();
    }
}
