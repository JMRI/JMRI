package jmri.time;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyVetoException;
import java.util.ArrayList;
import java.util.List;

import jmri.InstanceManager;
import jmri.Manager;
import jmri.time.implementation.InternalTimeProvider;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for the CurrentTimeProviderHandler class.
 * @author Daniel Bergqvist (C) 2025
 */
public class CurrentTimeProviderHandlerTest {

    private TimeProviderManager manager;
    private CurrentTimeProviderHandler handler;

    private TimeProvider computerClock() {
        return manager.getBySystemName(manager.makeSystemName("SystemClock"));
    }

    @Test
    public void testCheckStartValues(){
        assertNotNull(handler);
        assertNotNull(handler.getCurrentTimeProvider());
        assertTrue(handler.getCurrentTimeProvider().isRunning(), "the internal clock runs");
    }

    @Test
    public void testAnyTimeProviderCanBeCurrent() {
        TimeProvider internal = handler.getCurrentTimeProvider();
        TimeProvider computer = computerClock();
        assertNotNull(computer);
        assertNotSame(internal, computer);

        handler.setCurrentTimeProvider(computer);
        assertSame(computer, handler.getCurrentTimeProvider());

        handler.setCurrentTimeProvider(internal);
        assertSame(internal, handler.getCurrentTimeProvider());
    }

    @Test
    public void testSwitchFiresEvent() {
        TimeProvider internal = handler.getCurrentTimeProvider();
        TimeProvider computer = computerClock();
        List<PropertyChangeEvent> events = new ArrayList<>();
        handler.addPropertyChangeListener(
                CurrentTimeProviderHandler.PROPERTY_CHANGE_CURRENT_TIME_PROVIDER, events::add);

        handler.setCurrentTimeProvider(computer);
        assertEquals(1, events.size());
        assertSame(internal, events.get(0).getOldValue());
        assertSame(computer, events.get(0).getNewValue());

        handler.setCurrentTimeProvider(computer);
        assertEquals(1, events.size(), "no event when the current time provider doesn't change");
    }

    @Test
    public void testOnlyTheCurrentTimeProvidersEventsArePassedOn() {
        TimeProvider internal = handler.getCurrentTimeProvider();
        TimeProvider computer = computerClock();
        List<PropertyChangeEvent> events = new ArrayList<>();
        handler.addPropertyChangeListener(TimeProvider.PROPERTY_CHANGE_RUN, events::add);

        handler.setCurrentTimeProvider(computer);
        ((RunSetter) internal).stop();
        assertTrue(events.isEmpty(), "the internal clock is no longer current");
    }

    @Test
    public void testTimeProviderThatCantBeCurrentIsRefused() {
        InternalTimeProvider follower = new InternalTimeProvider("IZTESTFOLLOWER") {
            @Override
            public boolean canBeCurrent() {
                return false;
            }
        }.init();
        TimeProvider before = handler.getCurrentTimeProvider();
        try {
            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> handler.setCurrentTimeProvider(follower));
            assertTrue(ex.getMessage().contains(follower.getDisplayName()), ex.getMessage());
            assertSame(before, handler.getCurrentTimeProvider(), "unchanged when refused");
        } finally {
            follower.dispose();
        }
    }

    @Test
    public void testInternalClockCannotBeDeleted() {
        TimeProvider internal = handler.getCurrentTimeProvider();
        PropertyVetoException ex = assertThrows(PropertyVetoException.class,
                () -> manager.deleteBean(internal, Manager.PROPERTY_CAN_DELETE));
        assertEquals(Manager.PROPERTY_DO_NOT_DELETE, ex.getPropertyChangeEvent().getPropertyName());
        assertSame(internal, manager.getBySystemName(internal.getSystemName()), "still registered");
    }

    @Test
    public void testDeletedCurrentChangesToInternal() throws PropertyVetoException {
        TimeProvider internal = handler.getCurrentTimeProvider();
        TimeProvider computer = computerClock();
        handler.setCurrentTimeProvider(computer);

        // "CanDelete" always throws, to give the table its warnings
        PropertyVetoException ex = assertThrows(PropertyVetoException.class,
                () -> manager.deleteBean(computer, Manager.PROPERTY_CAN_DELETE));
        assertEquals(Manager.PROPERTY_CAN_DELETE, ex.getPropertyChangeEvent().getPropertyName(), "a warning, not a refusal");
        assertTrue(ex.getMessage().contains("current time provider"), ex.getMessage());

        manager.deleteBean(computer, Manager.PROPERTY_DO_DELETE);
        assertSame(internal, handler.getCurrentTimeProvider());
        assertNull(manager.getBySystemName(computer.getSystemName()), "deleted");
        JUnitAppender.assertWarnMessageStartingWith(computer.getDisplayName() + " can no longer be the current time provider");
    }

    // a clock that a test can make unable to be current, as a hardware clock that loses its time
    private static class LosingClock extends InternalTimeProvider {
        private boolean _canBeCurrent = true;

        LosingClock(String systemName) {
            super(systemName);
        }

        @Override
        public boolean canBeCurrent() {
            return _canBeCurrent;
        }

        void setCanBeCurrent(boolean canBeCurrent) {
            boolean old = _canBeCurrent;
            _canBeCurrent = canBeCurrent;
            firePropertyChange(PROPERTY_CHANGE_CAN_BE_CURRENT, old, canBeCurrent);
        }
    }

    @Test
    public void testLostCurrentChangesToInternalAndNotBack() {
        TimeProvider internal = handler.getCurrentTimeProvider();
        LosingClock lcc = new LosingClock("IZTESTLOSING");
        lcc.init();
        List<PropertyChangeEvent> lostEvents = new ArrayList<>();
        handler.addPropertyChangeListener(
                CurrentTimeProviderHandler.PROPERTY_CHANGE_CURRENT_TIME_PROVIDER_LOST, lostEvents::add);
        try {
            handler.setCurrentTimeProvider(lcc);

            lcc.setCanBeCurrent(false);
            JUnitUtil.waitFor(() -> !lostEvents.isEmpty(), "lost event");
            assertSame(internal, handler.getCurrentTimeProvider(), "changed to the internal clock");
            assertEquals(1, lostEvents.size(), "one lost event");
            assertSame(lcc, lostEvents.get(0).getOldValue());
            assertSame(internal, lostEvents.get(0).getNewValue());
            JUnitAppender.assertWarnMessageStartingWith(lcc.getDisplayName() + " can no longer be the current time provider");

            lcc.setCanBeCurrent(true);
            ThreadingUtil.runOnGUI(() -> {}); // let the queued handler check run
            assertSame(internal, handler.getCurrentTimeProvider(), "does not change back");
        } finally {
            lcc.dispose();
        }
    }

    @Test
    public void testLostCurrentFromHardwareThreadChangesToInternal() throws InterruptedException {
        TimeProvider internal = handler.getCurrentTimeProvider();
        LosingClock lcc = new LosingClock("IZTESTLOSING");
        lcc.init();
        try {
            handler.setCurrentTimeProvider(lcc);

            // a hardware clock moves the change from its connection thread to the GUI thread
            Thread hardware = new Thread(() -> ThreadingUtil.runOnGUIEventually(() -> lcc.setCanBeCurrent(false)),
                    "test hardware thread");
            hardware.start();
            hardware.join();
            JUnitUtil.waitFor(() -> handler.getCurrentTimeProvider() == internal, "changed to the internal clock");
            JUnitAppender.assertWarnMessageStartingWith(lcc.getDisplayName() + " can no longer be the current time provider");
        } finally {
            lcc.dispose();
        }
    }

    @Test
    public void testLostClockThatIsNotCurrentIsIgnored() {
        TimeProvider internal = handler.getCurrentTimeProvider();
        LosingClock lcc = new LosingClock("IZTESTLOSING");
        lcc.init();
        List<PropertyChangeEvent> lostEvents = new ArrayList<>();
        handler.addPropertyChangeListener(
                CurrentTimeProviderHandler.PROPERTY_CHANGE_CURRENT_TIME_PROVIDER_LOST, lostEvents::add);
        try {
            lcc.setCanBeCurrent(false);
            ThreadingUtil.runOnGUI(() -> {}); // let the queued handler check run
            assertSame(internal, handler.getCurrentTimeProvider());
            assertTrue(lostEvents.isEmpty(), "no lost event");
        } finally {
            lcc.dispose();
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initDefaultUserMessagePreferences();
        JUnitUtil.initTimeProviderManager();
        manager = InstanceManager.getDefault(TimeProviderManager.class);
        handler = manager.getCurrentTimeProviderHandler();
    }

    @AfterEach
    public void tearDown(){
        JUnitUtil.tearDown();
    }

}
