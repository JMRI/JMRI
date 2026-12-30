package jmri.jmrit.trainrecord.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;
import jmri.util.swing.JemmyUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JDialogOperator;
import org.netbeans.jemmy.operators.JFileChooserOperator;
import org.netbeans.jemmy.operators.JFrameOperator;

/**
 * The Diagnostics window traces train tracking's changes.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class DiagnosticsFrameTest {

    @Test
    public void testTrace() {
        Block a = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        a.setUserName("Yard Road 2");
        TrainRecord before = InstanceManager.getDefault(TrainRecordManager.class).newRecord("T1");

        new DiagnosticsFrame.Action().actionPerformed(null);
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("DiagnosticsTitle"));
        DiagnosticsFrame frame = (DiagnosticsFrame) f.getWindow();

        ThreadingUtil.runOnLayout(() -> before.place(List.of(a), false));
        JUnitUtil.waitFor(() -> frame.getTrace().contains("T1: Placed in Yard Road 2"), "a train already there");
        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(TrainRecordManager.class).newRecord("T2")
                .place(List.of(a), false));
        JUnitUtil.waitFor(() -> frame.getTrace().contains("New train record: T2"), "a new train");
        JUnitUtil.waitFor(() -> frame.getTrace().contains("T2: Placed in Yard Road 2"), "its change");
        assertTrue(frame.getTrace().endsWith("\n"));
        JUnitUtil.dispose(f.getWindow());
    }

    @TempDir
    File dir;

    /** Choose a file in the chooser the next click opens, from another thread, as a user would. */
    private static Thread choose(JFrameOperator f, File file) {
        Thread t = new Thread(() -> new JFileChooserOperator(f).chooseFile(file.getAbsolutePath()),
                "choose " + file.getName());
        t.start();
        return t;
    }

    @Test
    public void testRecordReplayAndSave() throws IOException {
        Block a = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        a.setUserName("Yard Road 2");
        a.setSensor("IS1");
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        new DiagnosticsFrame.Action().actionPerformed(null);
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("DiagnosticsTitle"));
        DiagnosticsFrame frame = (DiagnosticsFrame) f.getWindow();
        assertFalse(frame.getReturnToStart().isEnabled(), "nothing replayed to return to the start of");

        // Record... then Stop Recording
        File recording = new File(dir, "recording.txt");
        Thread t = choose(f, recording);
        new JButtonOperator(f, Bundle.getMessage("DiagnosticsRecord")).doClick();
        JUnitUtil.waitFor(() -> !t.isAlive(), "recording file chosen");
        JButtonOperator stop = new JButtonOperator(f, Bundle.getMessage("DiagnosticsStop"));
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> frame.getTrace().contains(Bundle.getMessage("DiagnosticsRecording",
                recording.getPath())), "recording");
        stop.doClick();
        JUnitUtil.waitFor(() -> frame.getTrace().contains(Bundle.getMessage("DiagnosticsRecorded", 1)),
                "stopped with the one sensor change recorded");
        new JButtonOperator(f, Bundle.getMessage("DiagnosticsRecord")); // the button is Record... again
        List<String> lines = Files.readAllLines(recording.toPath(), StandardCharsets.UTF_8);
        assertEquals(jmri.jmrit.trainrecord.TrainTrackingRecording.HEADER, lines.get(0));
        assertTrue(lines.stream().anyMatch(l -> l.matches("\\d+\traw\tIS1\tACTIVE")), lines.toString());

        // Replay... puts the sensor back as recorded
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        Thread r = choose(f, recording);
        new JButtonOperator(f, Bundle.getMessage("DiagnosticsReplay")).doClick();
        JUnitUtil.waitFor(() -> !r.isAlive(), "recording chosen to replay");
        JUnitUtil.waitFor(() -> sm.provideSensor("IS1").getKnownState() == Sensor.ACTIVE, "replayed");
        assertTrue(frame.getTrace().contains(Bundle.getMessage("DiagnosticsReplaying", recording.getPath(), 0)),
                frame.getTrace());
        JUnitUtil.waitFor(() -> frame.getTrace().contains(Bundle.getMessage("DiagnosticsReplayed",
                recording.getName())), "the trace says when the replay has finished");

        // Return to Start puts the sensor back as the recording started
        assertTrue(frame.getReturnToStart().isEnabled(), "a recording replayed");
        new JButtonOperator(f, Bundle.getMessage("DiagnosticsReturnToStart")).doClick();
        JUnitUtil.waitFor(() -> sm.provideSensor("IS1").getKnownState() == Sensor.INACTIVE, "back to the start");
        JUnitUtil.waitFor(() -> frame.getTrace().contains(Bundle.getMessage("DiagnosticsReturnedToStart",
                recording.getPath())), "said so");

        // Save Diagnostics...
        File saved = new File(dir, "diagnostics.txt");
        Thread s = choose(f, saved);
        new JButtonOperator(f, Bundle.getMessage("DiagnosticsSave")).doClick();
        JUnitUtil.waitFor(() -> !s.isAlive(), "diagnostics file chosen");
        JUnitUtil.waitFor(() -> frame.getTrace().contains(Bundle.getMessage("DiagnosticsSaved", saved.getPath())),
                "saved");
        assertTrue(new String(Files.readAllBytes(saved.toPath()), StandardCharsets.UTF_8)
                .contains("Occupied, no train"), "what train tracking knows");

        // Replay... of a file that isn't a recording says so
        File other = new File(dir, "other.txt");
        Files.write(other.toPath(), List.of("something else"), StandardCharsets.UTF_8);
        Thread o = choose(f, other);
        Thread ok = new Thread(() -> {
            JDialogOperator d = new JDialogOperator(Bundle.getMessage("DiagnosticsTitle"));
            new JButtonOperator(d, "OK").doClick();
        }, "close the error");
        ok.start();
        new JButtonOperator(f, Bundle.getMessage("DiagnosticsReplay")).doClick();
        JUnitUtil.waitFor(() -> !o.isAlive() && !ok.isAlive(), "the error shown and closed");
        JUnitUtil.dispose(f.getWindow());
    }

    @Test
    public void testButtonsWholeInASmallWindow() {
        ThreadingUtil.runOnGUI(() -> new DiagnosticsFrame.Action().actionPerformed(null));
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("DiagnosticsTitle"));
        JemmyUtil.assertButtonsWholeWhenSmall(f.getWindow(), Bundle.getMessage("DiagnosticsSave"));

        Thread t = choose(f, new File(dir, "recording.txt"));
        new JButtonOperator(f, Bundle.getMessage("DiagnosticsRecord")).doClick();
        JUnitUtil.waitFor(() -> !t.isAlive(), "recording file chosen");
        JButtonOperator stop = new JButtonOperator(f, Bundle.getMessage("DiagnosticsStop"));
        JemmyUtil.assertButtonsWholeWhenSmall(f.getWindow(), Bundle.getMessage("DiagnosticsStop"));
        stop.doClick();
        JUnitUtil.dispose(f.getWindow());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
