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
 * Tests for ToggleTimeProvider class.
 */
public class ToggleTimeProviderTest extends AbstractTimeConsumerTestBase {

    @Override
    protected AbstractTimeConsumer makeConsumer(TimeProvider followed) {
        return new ToggleTimeProvider("IUTOGGLE", followed, computer).init();
    }

    private ToggleTimeProvider toggle() {
        return (ToggleTimeProvider) consumer;
    }

    private SelectTimeProvider main() {
        return (SelectTimeProvider) InstanceManager.getDefault(TimeProviderManager.class).getTimeProvider();
    }

    @Test
    public void testChangeAndChangeBack() {
        assertFalse(toggle().isAlternateActive());
        assertSame(internal, consumer.getFollowedTimeProvider());
        toggle().setAlternateActive(true);
        assertTrue(toggle().isAlternateActive());
        assertSame(computer, consumer.getFollowedTimeProvider());
        toggle().setAlternateActive(false);
        assertSame(internal, consumer.getFollowedTimeProvider());
    }

    @Test
    public void testLinkInUseChanges() {
        TimeProvider lcc = new LccLikeTimeProviderScaffold("IULCC");
        toggle().setAlternateTimeProvider(lcc);
        assertSame(internal, consumer.getFollowedTimeProvider(), "the alternate is not active");
        toggle().setDefaultTimeProvider(lcc);
        assertSame(lcc, consumer.getFollowedTimeProvider(), "follows the new one immediately");
    }

    @Test
    public void testMessageNamesTheGenerator() {
        toggle().setDefaultTimeProvider(computer);
        main().setFollowedTimeProvider(consumer);
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> main().stop());
        assertEquals("IUMainTimeProvider can't start or stop, because it follows IUSystemClock", ex.getMessage());
    }

    @Test
    public void testNullIsMain() {
        toggle().setDefaultTimeProvider(null);
        assertNull(toggle().getDefaultTimeProvider());
        assertSame(main(), consumer.getFollowedTimeProvider());
        main().setFollowedTimeProvider(computer);
        assertSame(main(), consumer.getFollowedTimeProvider());
        assertEquals(TimeProvider.Status.RUNNING, consumer.getStatus());
    }

    @Test
    public void testLoopThroughLinkNotInUse() {
        main().setFollowedTimeProvider(consumer);
        assertThrows(JmriTimeProviderLoopException.class, () -> toggle().setAlternateTimeProvider(null));
        assertSame(computer, toggle().getAlternateTimeProvider(), "no change when refused");
        assertThrows(JmriTimeProviderLoopException.class, () -> toggle().setDefaultTimeProvider(main()));
        assertSame(internal, toggle().getDefaultTimeProvider(), "no change when refused");
    }

    @Test
    public void testStopOld() {
        internal.start();
        toggle().setAlternateActive(true);
        assertTrue(internal.isRunning(), "the option is off by default");
        toggle().setAlternateActive(false);

        toggle().setStopOld(true);
        toggle().setAlternateActive(true);
        assertFalse(internal.isRunning(), "stopped");
        assertTrue(consumer.isRunning(), "the computer time provider runs");
    }

    @Test
    public void testStopOldThatCannotStop() {
        toggle().setDefaultTimeProvider(computer);
        toggle().setAlternateTimeProvider(internal);
        toggle().setStopOld(true);
        assertDoesNotThrow(() -> toggle().setAlternateActive(true));
        assertTrue(toggle().isAlternateActive());
        assertSame(internal, consumer.getFollowedTimeProvider());
    }

    @Test
    public void testStopOldSameGenerator() {
        internal.start();
        SelectTimeProvider other = new SelectTimeProvider("IUOTHER", internal).init();
        toggle().setAlternateTimeProvider(other);
        toggle().setStopOld(true);
        toggle().setAlternateActive(true);
        assertTrue(internal.isRunning(), "it also gives the alternate time");
        toggle().setAlternateTimeProvider(computer);
        other.dispose();
    }

    @Test
    public void testNoAutomaticStart() {
        internal.start();
        toggle().setStopOld(true);
        toggle().setAlternateActive(true);
        toggle().setAlternateActive(false);
        assertFalse(internal.isRunning(), "the user starts it");
        assertFalse(consumer.isRunning());
    }

    @Test
    public void testRestartStopped() {
        internal.start();
        toggle().setStopOld(true);
        toggle().setRestartStopped(true);
        toggle().setAlternateActive(true);
        assertFalse(internal.isRunning(), "stopped");
        toggle().setAlternateActive(false);
        assertTrue(internal.isRunning(), "started again");
        assertTrue(consumer.isRunning());
    }

    @Test
    public void testRestartOnlyIfToggleStoppedIt() {
        internal.stop();
        toggle().setStopOld(true);
        toggle().setRestartStopped(true);
        toggle().setAlternateActive(true);
        toggle().setAlternateActive(false);
        assertFalse(internal.isRunning(), "the user stopped it before");
    }

    @Test
    public void testRestartWithoutStopOld() {
        internal.start();
        toggle().setRestartStopped(true);
        toggle().setAlternateActive(true);
        internal.stop();
        toggle().setAlternateActive(false);
        assertFalse(internal.isRunning(), "the user stopped it");
    }

    @Test
    public void testMessage() {
        LccLikeTimeProviderScaffold lcc = new LccLikeTimeProviderScaffold("IULCC");
        toggle().setAlternateTimeProvider(lcc);
        toggle().setAlternateMessage("Dinner break");
        assertNull(consumer.getMessage(), "alternate not active");
        List<PropertyChangeEvent> events = recordEvents(consumer);

        toggle().setAlternateActive(true);
        assertEquals("Dinner break", consumer.getMessage());
        assertMessageEvent(events, null, "Dinner break");

        lcc.setError("LCC network is down");
        assertEquals("LCC network is down", consumer.getMessage(), "an error is not hidden");
        assertMessageEvent(events, "Dinner break", "LCC network is down");

        lcc.clearError();
        assertEquals("Dinner break", consumer.getMessage());
        assertMessageEvent(events, "LCC network is down", "Dinner break");

        toggle().setAlternateActive(false);
        assertNull(consumer.getMessage(), "alternate not active");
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
