package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Timebase;
import jmri.implementation.DefaultTransit;
import jmri.jmrit.trainrecord.TrainTrackingWarnings;
import jmri.jmrit.trainrecord.TrainTrackingWarnings.Warning;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link LateTrainWarning}: each trip timed by a fast clock the test
 * sets on a minute at a time.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class LateTrainWarningTest {

    private Timebase clock;
    private Instant now = Instant.parse("2026-01-01T23:55:30Z"); // so that midnight passes too
    private ActiveTrain train;
    private LateTrainWarning late;

    /** The clock ticks on, minute by minute. */
    private void minutes(int n) {
        for (int i = 0; i < n; i++) {
            now = now.plusSeconds(60);
            ThreadingUtil.runOnGUI(() -> clock.setTime(now));
        }
    }

    private List<Warning> warnings() {
        ThreadingUtil.runOnGUI(() -> {
        }); // what is queued is done
        return InstanceManager.getDefault(TrainTrackingWarnings.class).getWarnings();
    }

    @Test
    public void testLateOnceATrip() {
        late.tripStarted();
        minutes(20);
        assertTrue(warnings().isEmpty(), "never, unless given a time");

        late.setMinutes(10);
        late.tripStarted();
        minutes(10);
        assertTrue(warnings().isEmpty(), "started part way through a minute: not ten yet");
        minutes(1);
        assertEquals(1, warnings().size());
        Warning w = warnings().get(0);
        assertEquals(Warning.Kind.LATE, w.getKind());
        assertEquals("Train late: Express, given 10 min, now in Yard", w.getTitle());
        train.setWaitingFor("turnout LT5");
        assertEquals("Train late: Express, given 10 min, now in Yard, waiting for turnout LT5", w.getTitle());
        minutes(30);
        assertEquals(List.of(w), warnings(), "warned once");

        late.tripOver();
        assertTrue(warnings().isEmpty(), "there at last");
        minutes(30);
        assertTrue(warnings().isEmpty(), "standing there isn't a trip");
    }

    @Test
    public void testEachTripTimedAfresh() {
        late.setMinutes(10);
        late.tripStarted();
        minutes(8);
        late.tripStarted();
        minutes(8);
        assertTrue(warnings().isEmpty(), "eight minutes into the second trip");
        minutes(3);
        assertEquals(1, warnings().size());
        late.tripStarted();
        assertTrue(warnings().isEmpty(), "off again");
        minutes(11);
        assertEquals(1, warnings().size(), "late again on the next trip");
    }

    @Test
    public void testStoppedClockDoesNotCount() {
        late.setMinutes(10);
        late.tripStarted();
        minutes(5);
        ThreadingUtil.runOnGUI(() -> clock.setRun(false));
        minutes(60);
        assertTrue(warnings().isEmpty(), "set on an hour while stopped");
        ThreadingUtil.runOnGUI(() -> clock.setRun(true));
        minutes(5);
        assertTrue(warnings().isEmpty(), "ten minutes run");
        minutes(1);
        assertEquals(1, warnings().size());
    }

    @Test
    public void testActiveTrainsTrips() {
        train.setWarnIfLateMinutes(3);
        assertEquals(3, train.getWarnIfLateMinutes());
        minutes(10);
        assertTrue(warnings().isEmpty(), "waiting to start isn't being late");
        train.setStarted();
        minutes(4);
        assertEquals(1, warnings().size());

        train.setRestart(ActiveTrain.NODELAY, 0, null, false);
        assertTrue(warnings().isEmpty(), "that trip done, and off at once on the next");
        minutes(4);
        assertEquals(1, warnings().size());

        train.restart();
        assertTrue(warnings().isEmpty(), "restarted");
        minutes(4);
        assertEquals(1, warnings().size());
        train.setMode(ActiveTrain.TERMINATED);
        assertTrue(warnings().isEmpty(), "terminated");
        train.restart();
        minutes(10);
        assertTrue(warnings().isEmpty(), "no trip of a terminated train is timed");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        clock = InstanceManager.getDefault(Timebase.class);
        ThreadingUtil.runOnGUI(() -> {
            clock.setRun(true);
            clock.setTime(now);
            clock.addMinuteChangeListener(e -> {
            }); // as Dispatcher does: the first starts the clock's ticking
        });
        train = new ActiveTrain(new DefaultTransit("TT1"), "Express", ActiveTrain.USER);
        train.setStartBlock(new Block("IB1", "Yard"));
        late = new LateTrainWarning(train);
    }

    @AfterEach
    public void tearDown() {
        late.tripOver();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
