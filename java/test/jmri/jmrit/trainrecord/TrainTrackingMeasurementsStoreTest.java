package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.jmrit.trainrecord.TrainTrackingMeasurements.Measurement;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What train tracking measures, kept between sessions.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainTrackingMeasurementsStoreTest {

    private static final long S = 1_000_000_000L;
    private SensorManager sm;
    private TrainRecordManager manager;
    private TrainTrackingMeasurements later;

    @TempDir
    File dir;

    private Block block(String name, int number, String sensor) {
        Block b = new Block("IB" + number, name);
        b.setLength(400);
        sm.provideSensor(sensor);
        b.setSensor(sensor);
        InstanceManager.getDefault(BlockManager.class).register(b);
        return b;
    }

    /** A second session's measurements, starting from what a file kept. */
    private TrainTrackingMeasurements nextSession(File f) {
        later = new TrainTrackingMeasurements(manager);
        assertTrue(ThreadingUtil.runOnGUIwithReturn(() -> TrainTrackingMeasurementsStore.load(later, f)));
        return later;
    }

    /** A stored figure for one way through B, from A to C, fitted with C's detector 0.3 s later than B's. */
    private static ObjectNode storedFitted(String bSensor) {
        Block a = new Block("IB1", "A");
        Block b = new Block("IB2", "B");
        Block c = new Block("IB3", "C");
        Measurement m = new Measurement(b, a, c);
        for (double profile : new double[]{100, 200, 400}) {
            m.add(400 / profile + 0.3, 400, profile);
        }
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        root.put("version", TrainTrackingMeasurements.STORED_VERSION);
        ObjectNode n = root.putArray("figures").addObject();
        n.put("kind", "crossing").put("block", "IB2").put("from", "IB1").put("to", "IB3");
        n.putObject("sensors").put("IB2", bSensor).put("IB3", "IS3");
        m.store(n);
        return root;
    }

    @Test
    public void testWhatWasMeasuredIsKept() throws IOException {
        Block a = block("A", 1, "IS1");
        Block b = block("B", 2, "IS2");
        Block c = block("C", 3, "IS3");
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> manager.newRecord("T1"));
        ThreadingUtil.runOnLayout(() -> {
            measurements.measure(r, b, a, c, 0, 2 * S);
            measurements.measure(r, b, a, c, 10 * S, 14 * S);
            measurements.setDetectorDelay(c, 0.2);
            measurements.setDetectorEmptyDelay(a, 0.35);
        });
        File f = new File(new File(dir, "traintracking"), TrainTrackingMeasurementsStore.FILE_NAME);
        IOException failed = ThreadingUtil.runOnGUIwithReturn(() -> {
            try {
                TrainTrackingMeasurementsStore.save(measurements, f);
                return null;
            } catch (IOException ex) {
                return ex;
            }
        });
        assertNull(failed);
        assertTrue(f.isFile(), "its folder is made");
        assertFalse(new File(f.getParentFile(), f.getName() + ".new").exists(), "nothing left beside it");

        TrainTrackingMeasurements next = nextSession(f);
        List<Measurement> list = next.getMeasurements();
        assertEquals(1, list.size());
        assertEquals(2, list.get(0).getCrossings());
        assertEquals(150, list.get(0).getAverageSpeed(), 1e-9, "200 and 100 mm/s");
        assertEquals(0.2, next.getGivenDetectorDelays().get(c), 1e-9);
        assertEquals(0.35, next.getGivenDetectorEmptyDelays().get(a), 1e-9);
    }

    @Test
    public void testAFittedWayThroughIsKeptWhole() {
        block("A", 1, "IS1");
        Block b = block("B", 2, "IS2");
        block("C", 3, "IS3");
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        ThreadingUtil.runOnLayout(() -> measurements.restore(storedFitted("IS2")));
        Measurement m = measurements.getMeasurements(b).get(0);
        assertTrue(m.isFitted());
        assertEquals(0.3, m.getDetectorOffset(), 1e-9);
        assertEquals(3, m.getCompared());

        // what this session measures adds to it
        ThreadingUtil.runOnLayout(() -> measurements.restore(storedFitted("IS2")));
        assertEquals(6, m.getCrossings());
        assertEquals(0.3, m.getDetectorOffset(), 1e-9);
    }

    @Test
    public void testAFigureWaitsForItsBlocks() {
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        ThreadingUtil.runOnLayout(() -> measurements.restore(storedFitted("IS2")));
        assertTrue(measurements.getMeasurements().isEmpty(), "the panel file isn't loaded yet");
        assertEquals(1, measurements.toStored().path("figures").size(), "but it is still kept");

        block("A", 1, "IS1");
        Block b = block("B", 2, "IS2");
        block("C", 3, "IS3");
        assertEquals(1, measurements.getMeasurements(b).size(), "it joins once its Blocks are loaded");
        assertEquals(1, measurements.toStored().path("figures").size(), "and is kept once, not twice");
    }

    @Test
    public void testAFigureIsDroppedWhenItsDetectorIsAnotherOne() {
        block("A", 1, "IS1");
        block("B", 2, "IS7"); // B's detector is now on another sensor
        block("C", 3, "IS3");
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        ThreadingUtil.runOnLayout(() -> measurements.restore(storedFitted("IS2")));
        assertTrue(measurements.getMeasurements().isEmpty());
        assertEquals(0, measurements.toStored().path("figures").size(), "and not kept");
    }

    @Test
    public void testDropOutsHoldingTimesAndGivenDelays() {
        Block a = block("A", 1, "IS1");
        Block b = block("B", 2, "IS2");
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        root.put("version", TrainTrackingMeasurements.STORED_VERSION);
        ObjectNode drop = root.putArray("figures").addObject().put("kind", "dropOuts").put("block", "IB1").put("count", 3);
        drop.putObject("sensors").put("IB1", "IS1");
        ObjectNode held = root.withArray("figures").addObject().put("kind", "boundary").put("from", "IB1").put("to", "IB2")
                .put("count", 2).put("sum", 0.8).put("sumSquares", 0.34);
        held.putObject("sensors").put("IB1", "IS1").put("IB2", "IS2");
        ObjectNode given = root.withArray("figures").addObject().put("kind", "givenDelay").put("block", "IB2")
                .put("seconds", 0.1);
        given.putObject("sensors").put("IB2", "IS2");
        ThreadingUtil.runOnLayout(() -> {
            measurements.setDetectorDelay(b, 0.05); // given in this session: it stands
            measurements.restore(root);
        });
        assertEquals(3, measurements.getDropOuts(a));
        assertEquals(1, measurements.getBoundaries().size());
        assertEquals(0.4, measurements.getBoundaries().get(0).getEmptyDelay(), 1e-9);
        assertFalse(measurements.getBoundaries().get(0).isConsistent(),
                "sums kept by a version before 5.19.4 are shown, not relied on");
        assertEquals(0.05, measurements.getGivenDetectorDelays().get(b), 1e-9);
    }

    /**
     * A boundary's latest measurements are kept, so its delay is relied on
     * in the next session as it was in this one; and so is a detector's own
     * delay in reporting its Block empty, as given.
     */
    @Test
    public void testABoundarysLatestMeasurementsAndAGivenEmptyingDelayAreKept() {
        Block a = block("A", 1, "IS1");
        Block b = block("B", 2, "IS2");
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        root.put("version", TrainTrackingMeasurements.STORED_VERSION);
        ObjectNode held = root.putArray("figures").addObject().put("kind", "boundary").put("from", "IB1").put("to", "IB2")
                .put("count", 3).put("sum", 1.5).put("sumSquares", 0.7508);
        held.putArray("recent").add(0.5).add(0.52).add(0.48);
        held.putObject("sensors").put("IB1", "IS1").put("IB2", "IS2");
        ObjectNode given = root.withArray("figures").addObject().put("kind", "givenEmptyDelay").put("block", "IB2")
                .put("seconds", 0.3);
        given.putObject("sensors").put("IB2", "IS2");
        ThreadingUtil.runOnLayout(() -> measurements.restore(root));
        TrainTrackingMeasurements.Boundary m = measurements.getBoundaries().get(0);
        assertEquals(0.5, m.getEmptyDelay(), 1e-9);
        assertTrue(m.isConsistent());
        assertEquals(0.5, ThreadingUtil.runOnGUIwithReturn(() -> measurements.getEmptyLateness(a, b)), 1e-9);
        assertEquals(0.3, measurements.getGivenDetectorEmptyDelays().get(b), 1e-9);

        // and written again as they were
        ObjectNode again = ThreadingUtil.runOnGUIwithReturn(measurements::toStored);
        int boundaries = 0;
        int givens = 0;
        for (com.fasterxml.jackson.databind.JsonNode n : again.path("figures")) {
            if ("boundary".equals(n.path("kind").asText())) {
                boundaries++;
                assertEquals(3, n.path("recent").size());
                assertEquals(3, n.path("count").asInt(), "the sums too, for a version before 5.19.4");
            } else if ("givenEmptyDelay".equals(n.path("kind").asText())) {
                givens++;
                assertEquals(0.3, n.path("seconds").asDouble(), 1e-9);
            }
        }
        assertEquals(1, boundaries);
        assertEquals(1, givens);
    }

    @Test
    public void testAStoredFormItCantRead() {
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        ObjectNode root = JsonNodeFactory.instance.objectNode().put("version", 99);
        assertThrows(IllegalArgumentException.class, () -> measurements.restore(root));
    }

    @Test
    public void testAFileItCantReadStartsAfresh() throws IOException {
        File f = new File(dir, TrainTrackingMeasurementsStore.FILE_NAME);
        Files.write(f.toPath(), "not json {".getBytes(StandardCharsets.UTF_8));
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        assertFalse(ThreadingUtil.runOnGUIwithReturn(() -> TrainTrackingMeasurementsStore.load(measurements, f)));
        JUnitAppender.assertWarnMessageStartingWith("Train tracking can't read the measurements kept in");
        assertTrue(measurements.getMeasurements().isEmpty());
        assertTrue(f.isFile(), "the file is left as it was");
    }

    @Test
    public void testStartingUpMakesNothingUntilTrainTrackingIsUsed() throws Exception {
        jmri.ShutDownManager sdm = InstanceManager.getDefault(jmri.ShutDownManager.class);
        List<Runnable> before = new java.util.ArrayList<>(sdm.getRunnables());
        jmri.profile.Profile profile = jmri.profile.ProfileManager.getDefault().getActiveProfile();
        TrainTrackingMeasurementsStore store = new TrainTrackingMeasurementsStore();
        InstanceManager.store(store, TrainTrackingMeasurementsStore.class);
        store.initialize(profile);
        assertFalse(InstanceManager.isInitialized(TrainTrackingMeasurements.class),
                "no file kept: train tracking's measurements aren't made at start-up");
        assertEquals(before, sdm.getRunnables(), "and nothing is kept at shut down");

        InstanceManager.getDefault(TrainTrackingMeasurements.class);
        List<Runnable> added = new java.util.ArrayList<>(sdm.getRunnables());
        added.removeAll(before);
        assertEquals(1, added.size(), "once they are, they are kept at shut down");
        sdm.deregister(added.get(0));
    }

    @Test
    public void testTheFileIsInTheUserFiles(@TempDir File userFiles) {
        File f = TrainTrackingMeasurementsStore.file(null);
        assertEquals("measurements.json", f.getName());
        assertEquals("traintracking", f.getParentFile().getName());

        jmri.profile.Profile profile = jmri.profile.ProfileManager.getDefault().getActiveProfile();
        JUnitUtil.initRosterConfigManager(); // setting the user files path tells the roster
        String before = jmri.util.FileUtil.getUserFilesPath(profile);
        try {
            jmri.util.FileUtil.setUserFilesPath(profile, userFiles.getPath() + File.separator);
            assertEquals(new File(new File(userFiles, "traintracking"), "measurements.json"),
                    TrainTrackingMeasurementsStore.file(profile));
        } finally {
            jmri.util.FileUtil.setUserFilesPath(profile, before);
        }
    }

    @BeforeEach
    public void setUp() throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        // no connections, so no layout hardware: the internal sensors are simulated trains' detectors
        JUnitUtil.initConnectionConfigManager();
        sm = InstanceManager.getDefault(SensorManager.class);
        manager = InstanceManager.getDefault(TrainRecordManager.class);
    }

    @AfterEach
    public void tearDown() {
        if (later != null) {
            later.dispose();
            later = null;
        }
        sm = null;
        manager = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
