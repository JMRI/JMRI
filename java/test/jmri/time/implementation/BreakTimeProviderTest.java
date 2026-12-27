package jmri.time.implementation;

import java.beans.PropertyChangeEvent;
import java.util.Collections;
import java.util.List;

import jmri.InstanceManager;
import jmri.time.*;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for BreakTimeProvider class.
 */
public class BreakTimeProviderTest extends AbstractTimeConsumerTestBase {

    @Override
    protected AbstractTimeConsumer makeConsumer(TimeProvider followed) {
        return new BreakTimeProvider("IUBREAK", followed, computer).init();
    }

    private BreakTimeProvider breakProvider() {
        return (BreakTimeProvider) consumer;
    }

    private SelectTimeProvider main() {
        return (SelectTimeProvider) InstanceManager.getDefault(TimeProviderManager.class).getTimeProvider();
    }

    @Test
    public void testChangeAndChangeBack() {
        assertFalse(breakProvider().isBreakActive());
        assertSame(internal, consumer.getFollowedTimeProvider());
        breakProvider().setBreakActive(true);
        assertTrue(breakProvider().isBreakActive());
        assertSame(computer, consumer.getFollowedTimeProvider());
        breakProvider().setBreakActive(false);
        assertSame(internal, consumer.getFollowedTimeProvider());
    }

    @Test
    public void testLinkInUseChanges() {
        TimeProvider lcc = new LccLikeTimeProviderScaffold("IULCC");
        breakProvider().setBreakTimeProvider(lcc);
        assertSame(internal, consumer.getFollowedTimeProvider(), "the break is not active");
        breakProvider().setNormalTimeProvider(lcc);
        assertSame(lcc, consumer.getFollowedTimeProvider(), "follows the new one immediately");
    }

    @Test
    public void testMessageNamesTheGenerator() {
        breakProvider().setNormalTimeProvider(computer);
        main().setFollowedTimeProvider(consumer);
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> main().stop());
        assertEquals("IUMainTimeProvider can't start or stop, because it follows IUSystemClock", ex.getMessage());
    }

    @Test
    public void testNullIsMain() {
        breakProvider().setNormalTimeProvider(null);
        assertNull(breakProvider().getNormalTimeProvider());
        assertSame(main(), consumer.getFollowedTimeProvider());
        main().setFollowedTimeProvider(computer);
        assertSame(main(), consumer.getFollowedTimeProvider());
        assertEquals(TimeProvider.Status.RUNNING, consumer.getStatus());
    }

    @Test
    public void testLoopThroughLinkNotInUse() {
        main().setFollowedTimeProvider(consumer);
        assertThrows(IllegalArgumentException.class, () -> breakProvider().setBreakTimeProvider(null));
        assertSame(computer, breakProvider().getBreakTimeProvider(), "no change when refused");
        assertThrows(IllegalArgumentException.class, () -> breakProvider().setNormalTimeProvider(main()));
        assertSame(internal, breakProvider().getNormalTimeProvider(), "no change when refused");
    }

    @Test
    public void testStopOld() {
        internal.start();
        breakProvider().setBreakActive(true);
        assertTrue(internal.isRunning(), "the option is off by default");
        breakProvider().setBreakActive(false);

        breakProvider().setStopOld(true);
        breakProvider().setBreakActive(true);
        assertFalse(internal.isRunning(), "stopped");
        assertTrue(consumer.isRunning(), "the computer time provider runs");
    }

    @Test
    public void testStopOldThatCannotStop() {
        breakProvider().setNormalTimeProvider(computer);
        breakProvider().setBreakTimeProvider(internal);
        breakProvider().setStopOld(true);
        assertDoesNotThrow(() -> breakProvider().setBreakActive(true));
        assertTrue(breakProvider().isBreakActive());
        assertSame(internal, consumer.getFollowedTimeProvider());
    }

    @Test
    public void testStopOldSameGenerator() {
        internal.start();
        SelectTimeProvider other = new SelectTimeProvider("IUOTHER", internal).init();
        breakProvider().setBreakTimeProvider(other);
        breakProvider().setStopOld(true);
        breakProvider().setBreakActive(true);
        assertTrue(internal.isRunning(), "it also gives the time in the break");
        breakProvider().setBreakTimeProvider(computer);
        other.dispose();
    }

    @Test
    public void testNoAutomaticStart() {
        internal.start();
        breakProvider().setStopOld(true);
        breakProvider().setBreakActive(true);
        breakProvider().setBreakActive(false);
        assertFalse(internal.isRunning(), "the user starts it");
        assertFalse(consumer.isRunning());
    }

    @Test
    public void testMessage() {
        LccLikeTimeProviderScaffold lcc = new LccLikeTimeProviderScaffold("IULCC");
        breakProvider().setBreakTimeProvider(lcc);
        breakProvider().setBreakMessage("Dinner break");
        assertNull(consumer.getMessage(), "no break");
        List<PropertyChangeEvent> events = recordEvents(consumer);

        breakProvider().setBreakActive(true);
        assertEquals("Dinner break", consumer.getMessage());
        assertMessageEvent(events, null, "Dinner break");

        lcc.setError("LCC network is down");
        assertEquals("LCC network is down", consumer.getMessage(), "an error is not hidden");
        assertMessageEvent(events, "Dinner break", "LCC network is down");

        lcc.clearError();
        assertEquals("Dinner break", consumer.getMessage());
        assertMessageEvent(events, "LCC network is down", "Dinner break");

        breakProvider().setBreakActive(false);
        assertNull(consumer.getMessage(), "no break");
        assertMessageEvent(events, "Dinner break", null);
    }

    // there is one message event, with these values
    private void assertMessageEvent(List<PropertyChangeEvent> events, String oldMessage, String newMessage) {
        assertEquals(1, Collections.frequency(names(events), TimeProvider.PROPERTY_CHANGE_MESSAGE), "events: " + names(events));
        events.removeIf(evt -> !TimeProvider.PROPERTY_CHANGE_MESSAGE.equals(evt.getPropertyName()));
        assertEquals(oldMessage, events.get(0).getOldValue());
        assertEquals(newMessage, events.get(0).getNewValue());
        events.clear();
    }

}
