package jmri.time;

import java.beans.PropertyChangeEvent;
import java.util.ArrayList;
import java.util.List;

import jmri.InstanceManager;
import jmri.time.implementation.InternalTimeProvider;
import jmri.util.JUnitUtil;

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
