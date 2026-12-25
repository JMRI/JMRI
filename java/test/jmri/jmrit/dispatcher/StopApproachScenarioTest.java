package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jmri.Block;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.Throttle;
import jmri.TrackPosition;
import jmri.Transit;
import jmri.TransitSection;
import jmri.TransitSectionAction;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.simulation.SimulatedLayout;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.SimulationTruth;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train that approaches its stops at Dispatcher's Stopping Speed, then at
 * a crawl ({@link AutoActiveTrain#setApproachStops}).
 * <p>
 * Dispatcher runs a simulated 300 mm train round the test loop, Line1 to
 * Line4 (900, 700, 900 and 700 mm), West (250 mm) and into Main (1200 mm),
 * each of Line1-2, Line3-4, West and Main a Section. Its loco runs at
 * 35 mm/s at its lowest speed step, its crawl, and Dispatcher's Stopping
 * Speed is set to Restricted, 15% of full throttle, about 70 mm/s. Where the
 * train really is, and how fast it is going, are the simulator's.
 */
@DisabledIfHeadless
public class StopApproachScenarioTest {

    private static final double CAUTION = 70.0;
    private static final double CRAWL = 35.0;

    private DispatcherScenario s;
    private Section west;
    private Section main;
    private Transit transit;
    private VirtualTrain train;
    private ActiveTrain at;
    private Trace trace;

    /**
     * Stopping 900 mm into Main. The train's tail leaves West 600 mm before
     * the stop, too far out to crawl from, so the train is at the Stopping
     * Speed by then, and crawls only at the end.
     */
    @Test
    public void testCautionThenCrawl() throws IOException, NamedBean.BadNameException {
        VirtualTrain train = runToMain(900.0f, true);
        assertEquals(900.0, SimulationTestUtil.truth(train).getFrontPositionMm(), 15.0, "stopped at its point");
        assertEquals(CAUTION, trace.speedIn("Main", 400.0), 8.0, "at the Stopping Speed after its tail left West");
        assertEquals(CAUTION, trace.speedIn("Main", 700.0), 8.0, "and still, 200 mm before the stop");
        assertEquals(CRAWL, trace.speedIn("Main", 870.0), 5.0, "at its crawl for the last of it");
        assertTrue(trace.speedIn("Line4", 100.0) > 150.0, "not slowed before it has to: " + trace.speedIn("Line4", 100.0));
    }

    /**
     * Stopping 150 mm into Main. The train's last fix is then its tail
     * leaving Line4, when its head is 50 mm into Main, so it is brought down
     * to its crawl before that, and to the Stopping Speed before its head
     * enters West: it slows in the Sections before the one it stops in.
     * Slowing only once it was in Main, it entered at its full speed with
     * 150 mm to stop in.
     */
    @Test
    public void testSlowsInTheSectionsBeforeTheOneItStopsIn() throws IOException, NamedBean.BadNameException {
        VirtualTrain train = runToMain(150.0f, true);
        assertEquals(150.0, SimulationTestUtil.truth(train).getFrontPositionMm(), 12.0, "stopped at its point");
        assertEquals(CAUTION, trace.speedIn("West", 50.0), 8.0, "at the Stopping Speed as its head entered West");
        assertEquals(CRAWL, trace.speedIn("Main", 60.0), 5.0, "at its crawl once its tail had left Line4");
        assertTrue(trace.speedIn("Line3", 100.0) > 150.0, "not slowed before it has to: " + trace.speedIn("Line3", 100.0));
    }

    /**
     * With the option off, the train slows only once its head is in Main, as
     * before.
     */
    @Test
    public void testOffSlowsOnlyInTheSectionItStopsIn() throws IOException, NamedBean.BadNameException {
        VirtualTrain train = runToMain(900.0f, false);
        assertEquals(900.0, SimulationTestUtil.truth(train).getFrontPositionMm(), 40.0, "stopped at its point");
        assertTrue(trace.speedIn("West", 200.0) > 200.0, "at its full speed in West: " + trace.speedIn("West", 200.0));
        assertTrue(trace.speedIn("Main", 400.0) > 100.0, "well above the Stopping Speed 500 mm before the stop: "
                + trace.speedIn("Main", 400.0));
    }

    /**
     * Stock stands in Main, so the train is given the line only as far as
     * West, whose Stop Point is 200 mm into it. Its last fix before that is
     * its head entering West, so it is at its crawl by then, and at the
     * Stopping Speed before its tail leaves Line3, 600 mm before the stop.
     */
    @Test
    public void testStopsAtAStopPointWhenNoMoreIsAllocated() throws IOException, NamedBean.BadNameException {
        lay();
        west.setStopPointMm(Section.FORWARD, 200.0f);
        s.place("Stock", SimulationTestLayouts.Loco.TANK, 300, "Main", "West", 1100);
        setOut(900.0f, true);
        s.waitFor(() -> trace.sample() == s.block("West"), "train into West");
        s.waitFor(() -> trace.sample() != null && at.getAutoActiveTrain().getThrottle().getSpeedSetting() <= 0.0f
                && SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "train stopped");
        assertEquals(s.block("West"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in West");
        assertEquals(200.0, SimulationTestUtil.truth(train).getFrontPositionMm(), 12.0, "stopped at the Stop Point");
        assertEquals(CAUTION, trace.speedIn("Line4", 320.0), 8.0, "at the Stopping Speed as its tail left Line3");
        assertEquals(CRAWL, trace.speedIn("West", 20.0), 5.0, "at its crawl as its head entered West");
        assertEquals(CRAWL, trace.speedIn("West", 150.0), 5.0, "and to the stop: not taken faster again");
        assertTrue(trace.speedIn("Line3", 300.0) > 150.0, "not slowed before it has to: " + trace.speedIn("Line3", 300.0));
    }

    /**
     * Stopped at the Stop Point in West, the train is given Main, and has
     * 950 mm to its stop there, 900 mm into Main. From the speed it is told
     * to run at it would have to slow at once, so it runs meanwhile at the
     * highest speed it can keep for two seconds, about 90 mm/s, then comes
     * down to the Stopping Speed before its tail leaves West.
     */
    @Test
    public void testFromAStandNearItsStop() throws IOException, NamedBean.BadNameException {
        lay();
        west.setStopPointMm(Section.FORWARD, 200.0f);
        VirtualTrain stock = s.place("Stock", SimulationTestLayouts.Loco.TANK, 300, "Main", "West", 1100);
        setOut(900.0f, true);
        s.waitFor(() -> trace.sample() == s.block("West"), "train into West");
        s.waitFor(() -> at.getAutoActiveTrain().getThrottle().getSpeedSetting() <= 0.0f
                && SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "train stopped");
        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(SimulatedLayout.class).remove(stock));
        runToStopInMain();
        assertEquals(900.0, SimulationTestUtil.truth(train).getFrontPositionMm(), 15.0, "stopped at its point");
        double ranAt = trace.speedIn("Main", 100.0);
        assertTrue(ranAt > CAUTION + 12.0 && ranAt < 130.0, "ran at what it could keep for a while: " + ranAt);
        assertEquals(CAUTION, trace.speedIn("Main", 400.0), 8.0, "at the Stopping Speed after its tail left West");
        assertEquals(CRAWL, trace.speedIn("Main", 870.0), 5.0, "at its crawl for the last of it");
    }

    /**
     * A train halted while it slows for a stop ahead is not started again
     * by a fix that arrives afterwards: here its tail is reported clear of
     * Line3 once it has been halted. Only being told to run starts a train.
     */
    @Test
    public void testAHaltedTrainIsNotStartedByAFix() throws IOException, NamedBean.BadNameException, jmri.JmriException {
        lay();
        west.setStopPointMm(Section.FORWARD, 200.0f);
        s.place("Stock", SimulationTestLayouts.Loco.TANK, 300, "Main", "West", 1100);
        setOut(900.0f, true);
        s.waitFor(() -> trace.sample() == s.block("Line4")
                && SimulationTestUtil.truth(train).getFrontPositionMm() >= 240.0, "train slowing in Line4");
        assertTrue(SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line3")), "its tail still in Line3");
        ThreadingUtil.runOnLayout(() -> at.getAutoActiveTrain().getAutoEngineer().setHalt(true));
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "train halted");
        double haltedAt = SimulationTestUtil.truth(train).getFrontPositionMm();
        assertTrue(SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line3")), "halted with its tail in Line3");
        Sensor line3 = s.block("Line3").getSensor();
        ThreadingUtil.runOnLayout(() -> {
            try {
                line3.setKnownState(Sensor.INACTIVE);
            } catch (jmri.JmriException e) {
                throw new IllegalStateException(e);
            }
        });
        JUnitUtil.waitFor(1500);
        assertEquals(0.0f, at.getAutoActiveTrain().getThrottle().getSpeedSetting(), 0.0001f, "still told to stand");
        assertEquals(haltedAt, SimulationTestUtil.truth(train).getFrontPositionMm(), 0.5, "and has not moved");
    }

    /**
     * The same, but Main clears while the train is slowing for the Stop
     * Point in West, and is allocated to it. The place it must stop at has
     * moved on, so it picks its speed up again, and stops 900 mm into Main.
     */
    @Test
    public void testRunsOnWhenMoreIsAllocated() throws IOException, NamedBean.BadNameException {
        lay();
        west.setStopPointMm(Section.FORWARD, 200.0f);
        VirtualTrain stock = s.place("Stock", SimulationTestLayouts.Loco.TANK, 300, "Main", "West", 1100);
        setOut(900.0f, true);
        s.waitFor(() -> trace.sample() == s.block("Line4")
                && SimulationTestUtil.truth(train).getFrontPositionMm() >= 320.0, "train well into Line4");
        assertEquals(CAUTION, SimulationTestUtil.truth(train).getSpeedMmPerSecond(), 8.0,
                "at the Stopping Speed for the stop in West");
        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(SimulatedLayout.class).remove(stock));
        runToStopInMain();
        assertEquals(900.0, SimulationTestUtil.truth(train).getFrontPositionMm(), 15.0, "stopped at its point");
        assertTrue(trace.speedIn("West", 200.0) > 100.0, "ran on once Main was its: " + trace.speedIn("West", 200.0));
        assertEquals(CAUTION, trace.speedIn("Main", 700.0), 8.0, "at the Stopping Speed 200 mm before the stop");
    }

    /**
     * A stopping sensor 10 mm before the stop, 900 mm into Main, and a
     * minimum reliable operating speed, which is then the train's crawl,
     * about 46 mm/s. The train comes up to the sensor at its crawl, and is
     * stopped by it.
     */
    @Test
    public void testCrawlsToAStoppingSensor() throws IOException, NamedBean.BadNameException, jmri.JmriException {
        lay();
        Sensor stop = InstanceManager.getDefault(SensorManager.class).provideSensor("ISSTOP");
        stop.setKnownState(Sensor.INACTIVE);
        new TrackPosition(s.block("Main"), s.block("West"), 890.0).setOn(stop);
        main.setForwardStoppingSensorName(stop.getSystemName());
        TrainInfo i = info(900.0f, true);
        i.setMinReliableOperatingSpeed(0.1f);
        setOut(i);
        runToStopInMain();
        double front = SimulationTestUtil.truth(train).getFrontPositionMm();
        assertEquals(Sensor.ACTIVE, stop.getKnownState(), "reached its stopping sensor");
        assertTrue(front >= 890.0 && front <= 915.0, "stopped just beyond its stopping sensor: " + front);
        assertEquals(CAUTION, trace.speedIn("Main", 700.0), 8.0, "at the Stopping Speed 200 mm before the stop");
        assertEquals(46.0, trace.speedIn("Main", 880.0), 6.0, "at its crawl as it came to the sensor");
    }

    /**
     * Out to its stop 900 mm into Main, then back, rear first, to stop with
     * its rear 900 mm into Line1-2, the Section it started from. It comes
     * up to both stops in the same way.
     */
    @Test
    public void testOutAndBack() throws IOException, NamedBean.BadNameException {
        lay();
        TrainInfo i = info(900.0f, true);
        i.setReverseAtEnd(true);
        setOut(i);
        s.waitFor(() -> trace.sample() == s.block("Main"), "train into Main");
        s.waitFor(() -> trace.sample() != null && at.isTransitReversed(), "reversed at the end of its Transit");
        assertEquals(900.0, trace.furthestIn("Main"), 15.0, "stopped at its point in Main");
        assertEquals(CAUTION, trace.speedIn("Main", 700.0), 8.0, "at the Stopping Speed 200 mm before the stop");
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line2")), "back into Line2");
        // its rear leads, 300 mm ahead of its front: 350 mm short of its stop its front is 450 mm into Line2
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line2")
                && SimulationTestUtil.truth(train).getFrontPositionMm() <= 450.0, "350 mm from its stop");
        assertEquals(-CAUTION, SimulationTestUtil.truth(train).getSpeedMmPerSecond(), 8.0,
                "backing at the Stopping Speed after its front left Line3");
        // its rear enters Line1, its last fix, 200 mm short of its stop
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontPositionMm() <= 290.0, "190 mm from its stop");
        assertEquals(-CRAWL, SimulationTestUtil.truth(train).getSpeedMmPerSecond(), 5.0,
                "backing at its crawl as its rear entered Line1");
        s.waitForStop(at, train);
        SimulationTruth.TrainTruth end = SimulationTestUtil.truth(train);
        assertEquals(s.block("Line2"), end.getFrontBlock(), "its front left in Line2");
        // its rear is 300 mm behind its front, and Line2 is 700 mm long
        assertEquals(900.0, 700.0 - end.getFrontPositionMm() + 300.0, 20.0, "its rear at its point in Line1-2");
    }

    /**
     * A plan starts from the speed the decoder has the loco at, not from the
     * speed last sent. The loco's decoder has three times the momentum
     * (CV4 12: about 11 s from full speed to a stand). Running at its line
     * speed in Line2, the train is told a quarter of that, and at once an
     * approach to a stop a long way on is planned for it, as a fix would
     * plan one. Such an approach first holds the speed the train is at. The
     * decoder has hardly begun to slow it, so it is held at about its line
     * speed. Taken to be at the quarter it had just been sent, it was held
     * at that, and every leg after was timed for a slower train than it was.
     */
    @Test
    public void testAnApproachIsPlannedFromTheSpeedTheDecoderIsAt() throws IOException, NamedBean.BadNameException {
        lay();
        setOut(info(900.0f, true), 12);
        s.waitFor(() -> trace.sample() == s.block("Line2")
                && SimulationTestUtil.truth(train).getFrontPositionMm() > 100.0, "train well into Line2");
        AutoActiveTrain aat = at.getAutoActiveTrain();
        float line = aat.getThrottle().getSpeedSetting();
        assertTrue(line > 0.4f, "at its line speed: " + line);
        float[] held = new float[1];
        ThreadingUtil.runOnLayout(() -> {
            aat.getAutoEngineer().setTargetSpeed(line / 4.0f);
            assertEquals(line / 4.0f, aat.getThrottle().getSpeedSetting(), 0.01f, "sent a quarter of its line speed");
            assertTrue(aat.getAutoEngineer().approachOverDistance(3000.0f, new ArrayList<>(), true, -1.0f, 0.15f,
                    at), "an approach is planned");
            held[0] = aat.getThrottle().getSpeedSetting();
        });
        assertEquals(line, held[0], 0.05f, "held at the speed its decoder has it at");
    }

    /**
     * A fix can be late, never early, so a train that has begun to slow for
     * its stop goes on slowing when a fix shows it to have more room than it
     * was taken to have. Running at its line speed in Line2, the train is
     * planned an approach to a stop 700 mm on, which has it slow at once,
     * and, as soon as it has begun to, one to the same stop from 2000 mm
     * out, as a late fix would plan one. A first plan from there keeps the
     * train's speed for about a metre, out of Line2, which is 700 mm long.
     * This one has it a fifth slower within about 350 mm, over 200 mm short
     * of the end of Line2.
     */
    @Test
    public void testSlowingForItsStopItGoesOnSlowingWhenAFixShowsMoreRoom() throws IOException,
            NamedBean.BadNameException {
        lay();
        setOut(info(900.0f, true));
        s.waitFor(() -> trace.sample() == s.block("Line2")
                && SimulationTestUtil.truth(train).getFrontPositionMm() > 100.0, "train well into Line2");
        AutoActiveTrain aat = at.getAutoActiveTrain();
        float line = aat.getThrottle().getSpeedSetting();
        double lineMms = SimulationTestUtil.truth(train).getSpeedMmPerSecond();
        assertTrue(line > 0.4f, "at its line speed: " + line);
        Object stop = new Object();
        ThreadingUtil.runOnLayout(() -> assertTrue(aat.getAutoEngineer().approachOverDistance(700.0f,
                new ArrayList<>(), true, -1.0f, 0.15f, stop), "an approach is planned"));
        s.waitFor(() -> aat.getThrottle().getSpeedSetting() < line, "it has begun to slow");
        ThreadingUtil.runOnLayout(() -> assertTrue(aat.getAutoEngineer().approachOverDistance(2000.0f,
                new ArrayList<>(), true, -1.0f, 0.15f, stop), "planned again from further out"));
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() < lineMms * 0.8
                || SimulationTestUtil.truth(train).getFrontBlock() != s.block("Line2"),
                "a fifth slower, or out of Line2");
        assertEquals(s.block("Line2"), SimulationTestUtil.truth(train).getFrontBlock(),
                "went on slowing: a fifth slower before the end of Line2");
    }

    /**
     * Once the train has been slowed for its stop it is not sent a higher
     * speed again before it stops. As its head was seen in the Section it
     * stops in, it was sent the speed it is told to run at for a moment, and
     * the stop there was then planned as from that speed.
     */
    @Test
    public void testNotSentItsLineSpeedAgainAsItEntersTheSectionItStopsIn() throws IOException,
            NamedBean.BadNameException {
        lay();
        List<Float> sent = new java.util.concurrent.CopyOnWriteArrayList<>();
        setOut(info(900.0f, true));
        at.getAutoActiveTrain().getThrottle().addPropertyChangeListener(e -> {
            if (jmri.Throttle.SPEEDSETTING.equals(e.getPropertyName())) {
                sent.add((Float) e.getNewValue());
            }
        });
        runToStopInMain();
        int slowed = 0;
        while (slowed < sent.size() && sent.get(slowed) >= 0.4f) {
            slowed++;
        }
        assertTrue(slowed < sent.size(), "it was slowed for its stop: " + sent);
        for (float setting : sent.subList(slowed, sent.size())) {
            assertTrue(setting < 0.45f, "not sent a speed near its line speed once slowed for its stop: " + sent);
        }
    }

    /** Have an action set the train's speed to half throttle, a time after its head enters a Section. */
    private void addSpeedAction(Section in, int delayMs) {
        for (TransitSection ts : transit.getTransitSectionList()) {
            if (ts.getSection() == in) {
                ts.addAction(new TransitSectionAction(TransitSectionAction.ENTRY, TransitSectionAction.SETCURRENTSPEED,
                        delayMs, 50, 0, "", ""));
            }
        }
    }

    /**
     * A Transit action that sets the train's speed as it comes up to its stop
     * sets a limit: the train goes on coming up to its stop, and is not sped
     * up. Before, the action's speed was kept until the next fix, and the
     * train entered Main, where it stops after 150 mm, at about 175 mm/s.
     */
    @Test
    public void testAnActionsSpeedIsALimit() throws IOException, NamedBean.BadNameException {
        lay();
        addSpeedAction(west, 1500);
        setOut(150.0f, true);
        List<Float> sent = new CopyOnWriteArrayList<>();
        s.waitFor(() -> trace.sample() == s.block("West"), "train into West");
        at.getAutoActiveTrain().getThrottle().addPropertyChangeListener(Throttle.SPEEDSETTING,
                e -> sent.add((Float) e.getNewValue()));
        runToStopInMain();
        assertEquals(150.0, SimulationTestUtil.truth(train).getFrontPositionMm(), 12.0, "stopped at its point");
        assertEquals(CAUTION, trace.speedIn("West", 200.0), 8.0, "at the Stopping Speed after the action");
        assertTrue(trace.speedIn("Main", 10.0) < 60.0, "and slower still into Main: " + trace.speedIn("Main", 10.0));
        assertTrue(sent.stream().allMatch(f -> f < 0.2f), "never sent the action's speed: " + sent);
    }

    /**
     * Once the train is stopping in the Section it stops in, an action's speed
     * is not set. Before, it was, until the next fix.
     */
    @Test
    public void testAnActionsSpeedIsNotSetOnceStopping() throws IOException, NamedBean.BadNameException {
        lay();
        addSpeedAction(main, 3500);
        setOut(900.0f, true);
        runToStopInMain();
        assertEquals(900.0, SimulationTestUtil.truth(train).getFrontPositionMm(), 15.0, "stopped at its point");
        assertEquals(CAUTION, trace.speedIn("Main", 500.0), 8.0, "at the Stopping Speed after the action");
        assertEquals(CAUTION, trace.speedIn("Main", 700.0), 8.0, "and still, 200 mm before the stop");
    }

    private VirtualTrain runToMain(float stopMm, boolean approach) throws IOException, NamedBean.BadNameException {
        lay();
        setOut(stopMm, approach);
        runToStopInMain();
        return train;
    }

    /** Make the Sections and the Transit, and set Dispatcher's Stopping Speed. */
    private void lay() throws NamedBean.BadNameException {
        Section line12 = s.section("Line1-2", null, "Line1", "Line2");
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        west = s.section("West", "Line4", "West");
        main = s.section("Main", "West", "Main");
        transit = s.transit("Round to Main", line12, line34, west, main);
        s.dispatcher().setStoppingSpeedName("Restricted");
    }

    private TrainInfo info(float stopMm, boolean approach) {
        TrainInfo i = s.trainInfo(transit, SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "Main");
        i.setUseSpeedProfile(true);
        i.setStopBySpeedProfile(true);
        i.setMaxSpeed(0.6f);
        i.setStopByDistanceMm(stopMm);
        i.setReckonInBlock(true);
        i.setApproachStops(approach);
        return i;
    }

    private void setOut(float stopMm, boolean approach) throws IOException {
        setOut(info(stopMm, approach));
    }

    /** Place the train in Line1 and have Dispatcher run it. */
    private void setOut(TrainInfo i) throws IOException {
        train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "East", 400);
        trace = new Trace(train);
        at = s.run(i);
    }

    /**
     * Place the train in Line1 and have Dispatcher run it, its loco's decoder
     * with a CV4 of the test's: in the roster entry's file, where both
     * Dispatcher and the simulated decoder read it.
     */
    private void setOut(TrainInfo i, int cv4) throws IOException {
        RosterEntry re = SimulationTestLayouts.rosterEntry(SimulationTestLayouts.Loco.DIESEL);
        File file = new File(Roster.getDefault().getRosterFilesLocation(), re.getId() + ".xml");
        String xml = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        String withCv4 = xml.replaceAll("(<CVvalue name=\"4\" value=\")\\d+", "$1" + cv4);
        assertTrue(!xml.equals(withCv4), "the roster file has a CV4 to change");
        Files.write(file.toPath(), withCv4.getBytes(StandardCharsets.UTF_8));
        train = VirtualTrain.builder("Goods").loco(SimulatedLoco.builder(re).length(200).build()).length(300).build();
        SimulationTestUtil.place(train, s.block("Line1"), s.block("East"), 400);
        JUnitUtil.waitFor(() -> s.block("Line1").getState() == Block.OCCUPIED, "Goods shown in Line1");
        trace = new Trace(train);
        at = s.run(i);
    }

    private void runToStopInMain() {
        s.waitFor(() -> trace.sample() == s.block("Main"), "train into Main");
        s.waitFor(() -> trace.sample() != null && at.getAutoActiveTrain() != null
                && at.getAutoActiveTrain().getThrottle() != null
                && at.getAutoActiveTrain().getThrottle().getSpeedSetting() <= 0.0f
                && SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0
                && at.getStatus() != ActiveTrain.RUNNING, "train stopped");
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
    }

    /**
     * Where a simulated train's front really was and how fast it was going,
     * sampled each time a wait looks at it.
     */
    private static final class Trace {

        private final VirtualTrain train;
        private final List<Object[]> samples = new ArrayList<>(); // Block, mm into it, mm/s

        Trace(VirtualTrain train) {
            this.train = train;
        }

        /**
         * @return the Block the train's front is in now
         */
        Block sample() {
            SimulationTruth.TrainTruth truth = SimulationTestUtil.truth(train);
            Block front = truth.getFrontBlock();
            if (front != null) {
                samples.add(new Object[]{front, truth.getFrontPositionMm(), truth.getSpeedMmPerSecond()});
            }
            return front;
        }

        /**
         * @return the furthest into a Block the train's front was seen, mm;
         *         below 0 if it never was
         */
        double furthestIn(String block) {
            double furthest = -1.0;
            for (Object[] sample : samples) {
                if (((Block) sample[0]).getDisplayName().equals(block)) {
                    furthest = Math.max(furthest, (Double) sample[1]);
                }
            }
            return furthest;
        }

        /**
         * @return the train's speed as its front was first seen a distance
         *         into a Block, mm/s
         */
        double speedIn(String block, double mm) {
            for (Object[] sample : samples) {
                if (((Block) sample[0]).getDisplayName().equals(block) && (Double) sample[1] >= mm) {
                    return (Double) sample[2];
                }
            }
            return Assertions.<Double>fail("the train's front was never seen " + mm + " mm into " + block);
        }
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        // no options left by another test
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
