package jmri.time;

import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Make sure that the jmri.time interfaces fit clocks that are not like the
 * internal clock. The tests use the clocks only through the interfaces.
 */
public class TimeInterfacesFitTest {

    private static final ChronoField[] FIELDS_MRC_DOES_NOT_HAVE = {ChronoField.YEAR,
            ChronoField.MONTH_OF_YEAR, ChronoField.DAY_OF_MONTH, ChronoField.DAY_OF_WEEK,
            ChronoField.SECOND_OF_MINUTE};

    private static final ChronoField[] ALL_FIELDS = {ChronoField.YEAR, ChronoField.MONTH_OF_YEAR,
            ChronoField.DAY_OF_MONTH, ChronoField.DAY_OF_WEEK, ChronoField.HOUR_OF_DAY,
            ChronoField.MINUTE_OF_HOUR, ChronoField.SECOND_OF_MINUTE};

    @Test
    public void testHoursAndMinutesClockTellsWhatItHas() {
        TimeSetter clock = new MrcLikeTimeProvider("IUMRC");
        assertTrue(clock.isSupported(ChronoField.HOUR_OF_DAY), "hours");
        assertTrue(clock.isSupported(ChronoField.MINUTE_OF_HOUR), "minutes");
        for (ChronoField field : FIELDS_MRC_DOES_NOT_HAVE) {
            assertFalse(clock.isSupported(field), field.toString());
            assertFalse(clock.isSettable(field), field.toString());
        }
        assertFalse(clock instanceof RunSetter, "cannot start or stop");
        assertTrue(clock.canBeConsumer(), "can follow");
    }

    @Test
    public void testHoursAndMinutesClockIgnoresTheDate() {
        TimeSetter clock = new MrcLikeTimeProvider("IUMRC");
        ZonedDateTime dateBefore = clock.getTime();
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(recorder);

        clock.setDateTime(ZonedDateTime.of(2026, 12, 4, 8, 0, 30, 0, ZoneOffset.UTC));

        assertEquals(LocalTime.of(8, 0), clock.getTime().toLocalTime(), "hours and minutes, no seconds");
        assertEquals(dateBefore.toLocalDate(), clock.getTime().toLocalDate(), "date ignored");
        assertTrue(recorder.names.contains(TimeProvider.PROPERTY_CHANGE_MINUTES), "minutes event fired");
    }

    @Test
    public void testHoursAndMinutesClockRateLimits() {
        Rate rate = new MrcLikeTimeProvider("IUMRC").getRate();
        assertFalse(rate.isRateInRange(0.5), "below 1");
        assertTrue(rate.isRateInRange(1), "1");
        assertTrue(rate.isRateInRange(60), "60");
        assertFalse(rate.isRateInRange(61), "above 60");
    }

    @Test
    public void testFullDateClockHasAllFields() {
        TimeSetter clock = new LccLikeTimeProvider("IULCC");
        for (ChronoField field : ALL_FIELDS) {
            assertTrue(clock.isSupported(field), field.toString());
            assertTrue(clock.isSettable(field), field.toString());
        }
        assertTrue(clock.canBeConsumer(), "can follow");
    }

    @Test
    public void testFullDateClockTimeChangesWhenTheNetworkReplies() {
        LccLikeTimeProvider lcc = new LccLikeTimeProvider("IULCC");
        TimeSetter clock = lcc;
        ZonedDateTime before = clock.getTime();
        ZonedDateTime newTime = ZonedDateTime.of(2026, 12, 4, 19, 30, 0, 0, ZoneOffset.UTC);
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(recorder);

        clock.setDateTime(newTime);
        assertEquals(before, clock.getTime(), "no change before the reply");
        assertTrue(recorder.names.isEmpty(), "no event before the reply");

        lcc.receive();
        assertEquals(newTime, clock.getTime(), "changed after the reply");
        assertTrue(recorder.names.contains(TimeProvider.PROPERTY_CHANGE_DATETIME), "event after the reply");
    }

    @Test
    public void testFullDateClockKeepsTheDateOfAnEarlierSet() {
        LccLikeTimeProvider lcc = new LccLikeTimeProvider("IULCC");
        TimeSetter clock = lcc;
        clock.setDateTime(ZonedDateTime.of(2026, 12, 4, 10, 0, 0, 0, ZoneOffset.UTC));
        clock.setTime(LocalTime.of(11, 0));
        lcc.receive();
        assertEquals(ZonedDateTime.of(2026, 12, 4, 11, 0, 0, 0, ZoneOffset.UTC), clock.getTime());
    }

    @Test
    public void testFullDateClockStopsWhenTheNetworkReplies() {
        LccLikeTimeProvider lcc = new LccLikeTimeProvider("IULCC");
        RunSetter clock = lcc;
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(recorder);

        clock.stop();
        assertTrue(clock.isRunning(), "still running before the reply");

        lcc.receive();
        assertFalse(clock.isRunning(), "stopped after the reply");
        assertTrue(recorder.names.contains(TimeProvider.PROPERTY_CHANGE_RUN), "event after the reply");
    }

    @Test
    public void testFullDateClockRateHasQuarterSteps() {
        Rate rate = new LccLikeTimeProvider("IULCC").getRate();
        ((RateSetter) rate).setRate(2.3);
        assertEquals(2.25, rate.getRate(), "quarter step");
        assertTrue(rate.isRateInRange(-512), "lowest");
        assertFalse(rate.isRateInRange(512), "above the highest");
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
