package jmri.jmrit.trainrecord.swing;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.File;
import java.io.IOException;

import javax.annotation.CheckForNull;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.TrainRecord;
import jmri.TrainRecord.Reason;
import jmri.TrainRecordManager;
import jmri.jmrit.trainrecord.TrainRecordReasons;
import jmri.jmrit.trainrecord.TrainTrackingDiagnostics;
import jmri.jmrit.trainrecord.TrainTrackingRecording;
import jmri.jmrit.trainrecord.TrainTrackingSessionRecorder;
import jmri.util.FileUtil;
import jmri.util.JmriJFrame;
import jmri.util.ThreadingUtil;
import jmri.util.swing.JmriJFileChooser;
import jmri.util.swing.JmriJOptionPane;
import jmri.util.swing.WindowUtil;

/**
 * The Diagnostics window: a trace of every change train tracking makes, as
 * it makes it; recording what train tracking is told, and replaying a
 * recording onto internal sensors; and saving everything train tracking
 * knows to a file. Opened from Tools &gt; Train Tracking &gt; Diagnostics.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class DiagnosticsFrame extends JmriJFrame {

    /** The most lines the trace keeps. */
    static final int TRACE_LINES = 1000;

    private final JTextArea trace = new JTextArea(20, 80);
    private final JButton record = new JButton(Bundle.getMessage("DiagnosticsRecord"));
    private final JButton replay = new JButton(Bundle.getMessage("DiagnosticsReplay"));
    private final JButton save = new JButton(Bundle.getMessage("DiagnosticsSave"));
    private final JButton toStart = new JButton(Bundle.getMessage("DiagnosticsReturnToStart"));
    private transient File replayed = null;
    private transient Thread replaying = null;
    private final transient PropertyChangeListener managerListener = this::managerChanged;
    private final transient PropertyChangeListener historyListener = this::historyChanged;
    private transient TrainTrackingRecording recording = null;

    /**
     * The menu item that opens the window.
     */
    public static class Action extends AbstractAction {

        /**
         * Make the menu item.
         */
        public Action() {
            super(Bundle.getMessage("MenuItemDiagnostics"));
        }

        @Override
        public void actionPerformed(java.awt.event.ActionEvent e) {
            DiagnosticsFrame f = InstanceManager.getOptionalDefault(DiagnosticsFrame.class).orElse(null);
            if (f == null || !f.isDisplayable()) {
                f = new DiagnosticsFrame();
                InstanceManager.setDefault(DiagnosticsFrame.class, f);
                f.initComponents();
                f.pack();
            }
            f.setVisible(true);
            f.toFront();
        }
    }

    /**
     * Make the window. Call {@link #initComponents()} to fill it.
     */
    public DiagnosticsFrame() {
        super(Bundle.getMessage("DiagnosticsTitle"), true, true);
    }

    /** {@inheritDoc} */
    @Override
    public void initComponents() {
        JPanel main = new JPanel(new BorderLayout(0, 6));
        main.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        trace.setEditable(false);
        trace.setLineWrap(true);
        trace.setWrapStyleWord(true);
        main.add(new JScrollPane(trace), BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        JButton clear = new JButton(Bundle.getMessage("DiagnosticsClear"));
        clear.setToolTipText(Bundle.getMessage("DiagnosticsClearHint"));
        clear.addActionListener(e -> trace.setText(""));
        record.setToolTipText(Bundle.getMessage("DiagnosticsRecordHint"));
        record.addActionListener(e -> recordPressed());
        replay.setToolTipText(Bundle.getMessage("DiagnosticsReplayHint"));
        replay.addActionListener(e -> replayPressed());
        save.setToolTipText(Bundle.getMessage("DiagnosticsSaveHint"));
        save.addActionListener(e -> savePressed());
        toStart.setToolTipText(Bundle.getMessage("DiagnosticsReturnToStartHint"));
        toStart.addActionListener(e -> returnToStartPressed());
        toStart.setEnabled(false);
        buttons.add(clear);
        buttons.add(record);
        buttons.add(replay);
        buttons.add(toStart);
        buttons.add(save);
        main.add(buttons, BorderLayout.SOUTH);
        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(main, BorderLayout.CENTER);
        addHelpMenu("package.jmri.jmrit.trainrecord.TrainTracking", true);
        WindowUtil.keepRowsWhole(this, buttons);

        ThreadingUtil.runOnLayout(() -> {
            TrainRecordManager m = InstanceManager.getDefault(TrainRecordManager.class);
            m.addPropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
            for (TrainRecord r : m.getRecords()) {
                r.addPropertyChangeListener(TrainRecord.PROPERTY_HISTORY, historyListener);
            }
        });
        File session = sessionFile();
        if (session != null) {
            traceLine(Bundle.getMessage("DiagnosticsSessionRecording", session.getPath()));
        }
    }

    /**
     * @return the file this session is being recorded to, or null if it isn't
     */
    @CheckForNull
    private static File sessionFile() {
        TrainTrackingSessionRecorder recorder = InstanceManager.getNullableDefault(TrainTrackingSessionRecorder.class);
        return recorder == null ? null : ThreadingUtil.runOnGUIwithReturn(recorder::getFile);
    }

    private void managerChanged(PropertyChangeEvent e) {
        if (e.getNewValue() instanceof TrainRecord) {
            ((TrainRecord) e.getNewValue()).addPropertyChangeListener(TrainRecord.PROPERTY_HISTORY, historyListener);
            traceLine(Bundle.getMessage("DiagnosticsNewTrain", ((TrainRecord) e.getNewValue()).getName()));
        }
        if (e.getOldValue() instanceof TrainRecord) {
            ((TrainRecord) e.getOldValue()).removePropertyChangeListener(TrainRecord.PROPERTY_HISTORY,
                    historyListener);
        }
    }

    private void historyChanged(PropertyChangeEvent e) {
        if (e.getNewValue() instanceof Reason) {
            traceLine(((TrainRecord) e.getSource()).getName() + ": "
                    + TrainRecordReasons.describe((Reason) e.getNewValue()));
        }
    }

    private void traceLine(String line) {
        ThreadingUtil.runOnGUIEventually(() -> {
            trace.append(line + "\n");
            int extra = trace.getLineCount() - TRACE_LINES;
            if (extra > 0) {
                try {
                    trace.replaceRange("", 0, trace.getLineStartOffset(extra));
                } catch (javax.swing.text.BadLocationException ex) {
                    trace.setText("");
                }
            }
        });
    }

    /**
     * @return the trace's text
     */
    String getTrace() {
        return trace.getText();
    }

    private void recordPressed() {
        if (recording != null) {
            stopRecording();
            return;
        }
        File file = choose(true, new File(FileUtil.getUserFilesPath(), "traintracking-recording.txt")); // NOI18N
        if (file == null) {
            return;
        }
        try {
            TrainTrackingRecording[] started = new TrainTrackingRecording[1];
            ThreadingUtil.runOnLayoutWithJmriException(() -> {
                try {
                    started[0] = new TrainTrackingRecording(file);
                } catch (IOException ex) {
                    throw new JmriException(ex);
                }
            });
            recording = started[0];
            record.setText(Bundle.getMessage("DiagnosticsStop"));
            WindowUtil.keepRowsWhole(this, record.getParent()); // the button may be wider now
            traceLine(Bundle.getMessage("DiagnosticsRecording", file.getPath()));
        } catch (JmriException ex) {
            error(ex.getMessage());
        }
    }

    private void stopRecording() {
        if (recording != null) {
            recording.stop();
            traceLine(Bundle.getMessage("DiagnosticsRecorded", recording.getEvents()));
            recording = null;
        }
        record.setText(Bundle.getMessage("DiagnosticsRecord"));
    }

    private void replayPressed() {
        File newest = TrainTrackingSessionRecorder.newest(null);
        File file = choose(false, newest != null ? newest
                : new File(FileUtil.getUserFilesPath(), "traintracking-recording.txt")); // NOI18N
        if (file == null) {
            return;
        }
        try {
            if (replaying != null) {
                replaying.interrupt(); // one replay at a time
            }
            long seconds = Math.round(TrainTrackingRecording.duration(file) / 1000.0);
            replaying = TrainTrackingRecording.replay(file, 1, all -> ThreadingUtil.runOnGUIEventually(() -> traceLine(
                    Bundle.getMessage(all ? "DiagnosticsReplayed" : "DiagnosticsReplayStopped", file.getName()))));
            replayed = file;
            toStart.setEnabled(true);
            traceLine(Bundle.getMessage("DiagnosticsReplaying", file.getPath(), seconds));
        } catch (IOException | JmriException ex) {
            error(ex.getMessage());
        }
    }

    /**
     * Stop the replay, if it is still running, and put back the state the
     * recording started with, its trains where they started.
     */
    void returnToStartPressed() {
        File file = replayed;
        Thread running = replaying;
        if (file == null) {
            return;
        }
        replaying = null;
        if (running != null) {
            running.interrupt();
        }
        ThreadingUtil.newThread(() -> {
            try {
                if (running != null) {
                    running.join(); // its last event is set before the start is put back
                }
                TrainTrackingRecording.returnToStart(file);
                ThreadingUtil.runOnGUIEventually(() -> traceLine(
                        Bundle.getMessage("DiagnosticsReturnedToStart", file.getPath())));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (IOException | JmriException ex) {
                ThreadingUtil.runOnGUIEventually(() -> error(ex.getMessage()));
            }
        }, "Train tracking return to start").start(); // NOI18N
    }

    /**
     * @return the Return to Start button, for tests
     */
    JButton getReturnToStart() {
        return toStart;
    }

    private void savePressed() {
        File file = choose(true, TrainTrackingDiagnostics.defaultFile());
        if (file == null) {
            return;
        }
        try {
            ThreadingUtil.runOnLayoutWithJmriException(() -> {
                try {
                    TrainTrackingDiagnostics.write(file);
                } catch (IOException ex) {
                    throw new JmriException(ex);
                }
            });
            traceLine(Bundle.getMessage("DiagnosticsSaved", file.getPath()));
        } catch (JmriException ex) {
            error(ex.getMessage());
        }
    }

    @CheckForNull
    private File choose(boolean saving, File offered) {
        JFileChooser chooser = new JmriJFileChooser(offered.getParentFile());
        chooser.setSelectedFile(offered);
        int answer = saving ? chooser.showSaveDialog(this) : chooser.showOpenDialog(this);
        return answer == JFileChooser.APPROVE_OPTION ? chooser.getSelectedFile() : null;
    }

    private void error(String message) {
        JmriJOptionPane.showMessageDialog(this, message, Bundle.getMessage("DiagnosticsTitle"),
                JmriJOptionPane.ERROR_MESSAGE);
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        stopRecording();
        ThreadingUtil.runOnLayout(() -> {
            TrainRecordManager m = InstanceManager.getDefault(TrainRecordManager.class);
            m.removePropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
            for (TrainRecord r : m.getRecords()) {
                r.removePropertyChangeListener(TrainRecord.PROPERTY_HISTORY, historyListener);
            }
        });
        super.dispose();
    }
}
