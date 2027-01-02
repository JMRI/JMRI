package jmri.time.implementation;

import java.beans.PropertyChangeEvent;
import java.time.*;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.List;

import jmri.InstanceManager;
import jmri.time.*;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests that are the same for all classes that extend AbstractTimeConsumer.
 */
public abstract class AbstractTimeConsumerTestBase {

    protected static final ZonedDateTime START = ZonedDateTime.of(2021, 12, 2, 0, 0, 0, 0, ZoneOffset.UTC);

    protected InternalTimeProvider internal;
    protected TimeProvider computer;
    protected AbstractTimeConsumer consumer;

    /**
     * Make the time consumer to test.
     * @param followed the time provider that it follows
     * @return the time consumer
     */
    protected abstract AbstractTimeConsumer makeConsumer(TimeProvider followed);

    protected static List<PropertyChangeEvent> recordEvents(TimeProvider tp) {
        List<PropertyChangeEvent> events = new ArrayList<>();
        tp.addPropertyChangeListener(events::add);
        return events;
    }

    protected static List<String> names(List<PropertyChangeEvent> events) {
        List<String> names = new ArrayList<>();
        events.forEach(evt -> names.add(evt.getPropertyName()));
        return names;
    }

    @Test
    public void testGivesValuesOfFollowed() {
        assertSame(internal, consumer.getFollowedTimeProvider());
        assertTrue(consumer.getSelectableTimeProviders().contains(internal), "selectable");
        assertEquals(START, consumer.getTime());
        assertSame(internal.getRate(), consumer.getRate());
        assertFalse(consumer.isRunning(), "stopped");
        assertEquals(TimeProvider.Status.STOPPED, consumer.getStatus());
        assertTrue(consumer.isSupported(ChronoField.YEAR), "has a year");

        AbstractTimeConsumer mrcConsumer = makeConsumer(new MrcLikeTimeProviderScaffold("IUMRC"));
        assertFalse(mrcConsumer.isSupported(ChronoField.YEAR), "has no year");
        assertFalse(mrcConsumer.isSettable(ChronoField.YEAR), "cannot set the year");
        assertTrue(mrcConsumer.isSettable(ChronoField.HOUR_OF_DAY), "can set the hour");
        mrcConsumer.dispose();
    }

    @Test
    public void testPassesEventsOn() {
        List<PropertyChangeEvent> events = recordEvents(consumer);
        internal.start();
        assertEquals(List.of(TimeProvider.PROPERTY_CHANGE_RUN, TimeProvider.PROPERTY_CHANGE_STATUS), names(events));
        assertSame(consumer, events.get(0).getSource());
        assertEquals(false, events.get(0).getOldValue());
        assertEquals(true, events.get(0).getNewValue());
    }

    @Test
    public void testOtherEventsAreNotPassedOn() {
        List<PropertyChangeEvent> events = recordEvents(consumer);
        internal.setComment("A comment");
        assertTrue(events.isEmpty(), "events: " + names(events));
    }

    @Test
    public void testSettersGoToFollowed() {
        assertTrue(consumer.canSetTime());
        assertTrue(consumer.canSetRun());
        ZonedDateTime newTime = START.withHour(8);
        consumer.setDateTime(newTime);
        assertEquals(newTime, internal.getTime());
        consumer.setTime(LocalTime.of(9, 0));
        assertEquals(START.withHour(9), internal.getTime());
        consumer.start();
        assertTrue(internal.isRunning(), "started");
        consumer.stop();
        assertFalse(internal.isRunning(), "stopped");
    }

    @Test
    public void testCannotSetWhenFollowedCannot() {
        AbstractTimeConsumer computerConsumer = makeConsumer(computer);
        assertFalse(computerConsumer.canSetTime());
        assertFalse(computerConsumer.canSetRun());
        assertFalse(computerConsumer.isSettable(ChronoField.HOUR_OF_DAY));
        assertRefused(computerConsumer, () -> computerConsumer.setDateTime(START));
        assertRefused(computerConsumer, () -> computerConsumer.setTime(LocalTime.NOON));
        assertRefused(computerConsumer, computerConsumer::start);
        assertRefused(computerConsumer, computerConsumer::stop);
        computerConsumer.dispose();
    }

    private void assertRefused(TimeProvider tp, org.junit.jupiter.api.function.Executable setter) {
        IllegalStateException ex = assertThrows(IllegalStateException.class, setter);
        assertTrue(ex.getMessage().contains(tp.getDisplayName()), ex.getMessage());
    }

    @Test
    public void testHasNoStartTime() {
        assertFalse(consumer.hasStartTime());
        assertFalse(consumer.isSetStartTime());
        assertThrows(UnsupportedOperationException.class, () -> consumer.getStartTime());
        assertThrows(UnsupportedOperationException.class, () -> consumer.setStartTime(START));
        assertThrows(UnsupportedOperationException.class, () -> consumer.setSetStartTime(true));
    }

    @Test
    public void testDisposeRemovesListener() {
        int before = internal.getNumPropertyChangeListeners();
        AbstractTimeConsumer second = makeConsumer(internal);
        assertNotEquals(before, internal.getNumPropertyChangeListeners());
        second.dispose();
        assertEquals(before, internal.getNumPropertyChangeListeners());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initDefaultUserMessagePreferences();
        JUnitUtil.initTimeProviderManager();
        TimeProviderManager manager = InstanceManager.getDefault(TimeProviderManager.class);
        computer = manager.getBySystemName(manager.makeSystemName("SystemClock"));
        internal = new InternalTimeProvider("IUTEST").init();
        internal.lockFromRunning();
        internal.setDateTime(START);
        consumer = makeConsumer(internal);
    }

    @AfterEach
    public void tearDown() {
        consumer.dispose();
        internal.dispose();
        JUnitUtil.tearDown();
    }

}
