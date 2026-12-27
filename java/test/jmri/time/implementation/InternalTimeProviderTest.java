package jmri.time.implementation;

import java.beans.PropertyChangeEvent;
import java.time.*;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.List;

import jmri.time.EventRecorder;
import jmri.time.RateSetter;
import jmri.time.TimeProvider;

import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for InternalTimeProvider class.
 *
 * @author Bob Jacobsen (c) 2025
 **/
public class InternalTimeProviderTest {

    InternalTimeProvider idt;
    ZonedDateTime time;

    @Test
    public void testCheckStartValues(){
        assertEquals(1.0, idt.getRate().getRate(), "initial rate");
        assertFalse(idt.isRunning(), "initial running");
    }

    @Test
    public void testHasAndCanSetAllDateAndTimeFields() {
        for (ChronoField field : new ChronoField[]{ChronoField.YEAR, ChronoField.MONTH_OF_YEAR,
                ChronoField.DAY_OF_MONTH, ChronoField.DAY_OF_WEEK, ChronoField.HOUR_OF_DAY,
                ChronoField.MINUTE_OF_HOUR, ChronoField.SECOND_OF_MINUTE}) {
            assertTrue(idt.isSupported(field), field.toString());
            assertTrue(idt.isSettable(field), field.toString());
        }
    }

    @Test
    public void testCanLeadAndFollow() {
        assertTrue(idt.canBeGenerator(), "can lead");
        assertTrue(idt.canBeConsumer(), "can follow");
    }

    @Test
    public void testSetTimeInSameMinuteFiresDatetime() {
        idt.setDateTime(ZonedDateTime.of(2026, 1, 15, 10, 5, 0, 0, ZoneOffset.UTC));
        EventRecorder recorder = new EventRecorder();
        idt.addPropertyChangeListener(TimeProvider.PROPERTY_CHANGE_DATETIME, recorder);
        idt.setDateTime(ZonedDateTime.of(2026, 1, 15, 10, 5, 30, 0, ZoneOffset.UTC));
        assertEquals(List.of(TimeProvider.PROPERTY_CHANGE_DATETIME), recorder.names);
    }

    @Test
    public void testSetTimeOfDayKeepsZone() {
        ZoneId denver = ZoneId.of("America/Denver");
        idt.setDateTime(ZonedDateTime.of(2026, 1, 15, 10, 0, 0, 0, denver));
        idt.setTime(LocalTime.of(6, 0));
        assertEquals(ZonedDateTime.of(2026, 1, 15, 6, 0, 0, 0, denver), idt.getTime());
    }

    @Test
    public void testFirstStartKeepsTimeSetBefore() {
        InternalTimeProvider clock = new InternalTimeProvider("IU2").init();
        ZonedDateTime sixAm = ZonedDateTime.of(1957, 6, 14, 6, 0, 0, 0, ZoneId.systemDefault());
        clock.setDateTime(sixAm);
        clock.start();
        assertEquals(sixAm.toLocalDate(), clock.getTime().toLocalDate(), "same day");
        assertEquals(6, clock.getTime().getHour(), "still around 6:00");
        clock.dispose();
    }

    @Test
    public void testTickExactlyOneMinuteLaterFiresMinutes() {
        long[] fakeNow = {1_000_000L};
        InternalTimeProvider clock = new InternalTimeProvider("IU2") {
            @Override
            long now() {
                return fakeNow[0];
            }
        };
        clock.init();
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(recorder);
        clock.start();
        clock.setDateTime(ZonedDateTime.of(2026, 11, 26, 10, 15, 30, 0, ZoneOffset.UTC));
        recorder.names.clear();

        // a stalled timer: the next tick comes exactly 60 s later, on the same second
        fakeNow[0] += 60_000;
        // on the GUI thread, like the clock's own timer, so the two ticks can't overlap
        ThreadingUtil.runOnGUI(clock::tick);

        assertEquals(ZonedDateTime.of(2026, 11, 26, 10, 16, 30, 0, ZoneOffset.UTC), clock.getTime());
        assertTrue(recorder.names.contains(TimeProvider.PROPERTY_CHANGE_SECONDS), "seconds event fired");
        assertTrue(recorder.names.contains(TimeProvider.PROPERTY_CHANGE_MINUTES), "minutes event fired");
        clock.dispose();
    }

    @Test
    public void testSetRateOnRateObjectFiresOneRateEvent() {
        EventRecorder recorder = new EventRecorder();
        idt.addPropertyChangeListener(recorder);
        ((RateSetter) idt.getRate()).setRate(4.0);
        assertEquals(4.0, idt.getRate().getRate(), "rate");
        assertEquals(List.of(TimeProvider.PROPERTY_CHANGE_RATE), recorder.names);
    }

    @Test
    public void testSetRateOnRateObjectDoesNotJump() {
        long[] fakeNow = {1_000_000L};
        InternalTimeProvider clock = new InternalTimeProvider("IU2") {
            @Override
            long now() {
                return fakeNow[0];
            }
        };
        clock.init();
        clock.start();
        clock.setDateTime(ZonedDateTime.of(2026, 11, 26, 10, 0, 0, 0, ZoneOffset.UTC));

        // 10 s at 1:1 then 1 s at 10:1 is 20 fast seconds; without catching up it would be 110
        fakeNow[0] += 10_000;
        ((RateSetter) clock.getRate()).setRate(10.0);
        fakeNow[0] += 1_000;
        ThreadingUtil.runOnGUI(clock::tick);

        assertEquals(ZonedDateTime.of(2026, 11, 26, 10, 0, 20, 0, ZoneOffset.UTC), clock.getTime());
        clock.dispose();
    }

    @Test
    public void testSetRateInternalFiresNoEvent() {
        EventRecorder recorder = new EventRecorder();
        idt.addPropertyChangeListener(recorder);
        ((RateSetter) idt.getRate()).setRateInternal(4.0);
        assertEquals(4.0, idt.getRate().getRate(), "rate");
        assertTrue(recorder.names.isEmpty(), "events: " + recorder.names);
    }

    @Test
    public void testStatusFollowsRun() {
        List<PropertyChangeEvent> events = new ArrayList<>();
        idt.addPropertyChangeListener(TimeProvider.PROPERTY_CHANGE_STATUS, events::add);

        idt.start();
        assertEquals(TimeProvider.Status.RUNNING, idt.getStatus());
        assertEquals(1, events.size());
        assertEquals(TimeProvider.Status.STOPPED, events.get(0).getOldValue());
        assertEquals(TimeProvider.Status.RUNNING, events.get(0).getNewValue());

        idt.stop();
        assertEquals(TimeProvider.Status.STOPPED, idt.getStatus());
        assertEquals(2, events.size());
        assertEquals(TimeProvider.Status.RUNNING, events.get(1).getOldValue());
        assertEquals(TimeProvider.Status.STOPPED, events.get(1).getNewValue());

        assertNull(idt.getMessage(), "no message");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initDefaultUserMessagePreferences();
        JUnitUtil.initTimeProviderManager();

        idt = new InternalTimeProvider("IU1");
        idt.init();
        idt.lockFromRunning();
        time = idt.getTime();
    }

    @AfterEach
    public void tearDown(){
        time = null;
        JUnitUtil.tearDown();
    }

}
