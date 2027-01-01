package jmri.time.implementation;

import java.beans.PropertyChangeEvent;
import java.util.List;
import java.util.Set;

import jmri.InstanceManager;
import jmri.time.*;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for SelectTimeProvider class.
 */
public class SelectTimeProviderTest extends AbstractTimeConsumerTestBase {

    @Override
    protected AbstractTimeConsumer makeConsumer(TimeProvider followed) {
        return new SelectTimeProvider("IUSELECT", followed).init();
    }

    private SelectTimeProvider select() {
        return (SelectTimeProvider) consumer;
    }

    @Test
    public void testChangeFiresEvents() {
        ((RateSetter) internal.getRate()).setRate(4.0);
        List<PropertyChangeEvent> events = recordEvents(consumer);

        select().setFollowedTimeProvider(computer);

        assertSame(computer, consumer.getFollowedTimeProvider());
        assertEquals(List.of(TimeConsumer.PROPERTY_CHANGE_FOLLOWED,
                TimeProvider.PROPERTY_CHANGE_SECONDS, TimeProvider.PROPERTY_CHANGE_MINUTES,
                TimeProvider.PROPERTY_CHANGE_DATETIME, TimeProvider.PROPERTY_CHANGE_RATE,
                TimeProvider.PROPERTY_CHANGE_RUN, TimeProvider.PROPERTY_CHANGE_STATUS), names(events));
        assertSame(internal, events.get(0).getOldValue());
        assertSame(computer, events.get(0).getNewValue());
        assertEquals(START.toEpochSecond(), events.get(1).getOldValue());
        assertEquals(4.0, events.get(4).getOldValue());
        assertEquals(1.0, events.get(4).getNewValue());
    }

    @Test
    public void testSameFollowedFiresNothing() {
        List<PropertyChangeEvent> events = recordEvents(consumer);
        select().setFollowedTimeProvider(internal);
        assertTrue(events.isEmpty(), "events: " + names(events));
    }

    @Test
    public void testOldFollowedIsIgnored() {
        select().setFollowedTimeProvider(new MrcLikeTimeProviderScaffold("IUMRC"));
        List<PropertyChangeEvent> events = recordEvents(consumer);
        internal.start();
        assertTrue(events.isEmpty(), "events: " + names(events));
    }

    @Test
    public void testErrorStaysSelected() {
        LccLikeTimeProviderScaffold lcc = new LccLikeTimeProviderScaffold("IULCC");
        select().setFollowedTimeProvider(lcc);
        lcc.setError("LCC network is down");
        assertSame(lcc, consumer.getFollowedTimeProvider(), "no automatic change");
        assertEquals(TimeProvider.Status.ERROR, consumer.getStatus());
        assertEquals("LCC network is down", consumer.getMessage());
        assertEquals(0.0, consumer.getRate().getRate());
    }

    @Test
    public void testNullIsMain() {
        SelectTimeProvider main = (SelectTimeProvider) InstanceManager.getDefault(TimeProviderManager.class)
                .getTimeProvider();
        select().setFollowedTimeProvider(null);
        assertSame(main, consumer.getFollowedTimeProvider());
        SelectTimeProvider second = new SelectTimeProvider("IUSECOND", null).init();
        assertSame(main, second.getFollowedTimeProvider());
        second.dispose();
        assertThrows(JmriTimeProviderLoopException.class, () -> main.setFollowedTimeProvider(null));
    }

    @Test
    public void testLoops() {
        SelectTimeProvider first = select();
        SelectTimeProvider second = new SelectTimeProvider("IUSECOND", first).init();
        SelectTimeProvider third = new SelectTimeProvider("IUTHIRD", second).init();
        for (TimeProvider tp : List.of(first, second, third)) {
            JmriTimeProviderLoopException ex = assertThrows(JmriTimeProviderLoopException.class,
                    () -> first.setFollowedTimeProvider(tp));
            assertTrue(ex.getMessage().contains(tp.getDisplayName()), ex.getMessage());
            assertSame(internal, first.getFollowedTimeProvider(), "no change when refused");
        }
        third.dispose();
        second.dispose();
    }

    @Test
    public void testLoopOnlyAfterNewSelection() {
        SelectTimeProvider first = select();
        SelectTimeProvider second = new SelectTimeProvider("IUSECOND", internal).init();
        // each one can select the other one, but there is no loop now
        first.setFollowedTimeProvider(second);
        assertThrows(JmriTimeProviderLoopException.class, () -> second.setFollowedTimeProvider(first));
        first.setFollowedTimeProvider(internal);
        second.setFollowedTimeProvider(first);
        assertSame(first, second.getFollowedTimeProvider());
        second.dispose();
    }

    @Test
    public void testLoopThroughLinkNotInUse() {
        SelectTimeProvider first = select();
        // it follows the computer, but it can change to the first one
        SelectTimeProvider other = new SelectTimeProvider("IUOTHER", computer) {
            @Override
            public Set<TimeProvider> getSelectableTimeProviders() {
                return Set.of(computer, first);
            }
        }.init();
        assertThrows(JmriTimeProviderLoopException.class, () -> first.setFollowedTimeProvider(other));
        other.dispose();
    }

}
