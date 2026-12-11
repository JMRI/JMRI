package jmri.time.implementation;

import java.time.*;
import java.time.temporal.ChronoField;

import jmri.time.EventRecorder;
import jmri.time.TimeProvider;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for ComputerTimeProvider class.
 */
public class ComputerTimeProviderTest {

    @Test
    public void testTickExactlyOneMinuteLaterFiresMinutes() {
        ZonedDateTime[] fakeNow = {ZonedDateTime.of(2026, 11, 26, 10, 15, 30, 0, ZoneOffset.UTC)};
        ComputerTimeProvider clock = new ComputerTimeProvider("IU3") {
            @Override
            ZonedDateTime now() {
                return fakeNow[0];
            }
        };
        clock.init();
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(recorder);

        // the computer slept: the next tick comes exactly 60 s later, on the same second
        fakeNow[0] = fakeNow[0].plusSeconds(60);
        // on the GUI thread, like the clock's own timer, so the two ticks can't overlap
        ThreadingUtil.runOnGUI(clock::tick);

        assertTrue(recorder.names.contains(TimeProvider.PROPERTY_CHANGE_SECONDS), "seconds event fired");
        assertTrue(recorder.names.contains(TimeProvider.PROPERTY_CHANGE_MINUTES), "minutes event fired");
        clock.dispose();
    }

    @Test
    public void testHasAllDateAndTimeFields() {
        ComputerTimeProvider clock = new ComputerTimeProvider("IU3");
        for (ChronoField field : new ChronoField[]{ChronoField.YEAR, ChronoField.MONTH_OF_YEAR,
                ChronoField.DAY_OF_MONTH, ChronoField.DAY_OF_WEEK, ChronoField.HOUR_OF_DAY,
                ChronoField.MINUTE_OF_HOUR, ChronoField.SECOND_OF_MINUTE}) {
            assertTrue(clock.isSupported(field), field.toString());
        }
        clock.dispose();
    }

    @Test
    public void testCanLeadButNotFollow() {
        ComputerTimeProvider clock = new ComputerTimeProvider("IU3");
        assertTrue(clock.canBeGenerator(), "can lead");
        assertFalse(clock.canBeConsumer(), "cannot follow");
        clock.dispose();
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
