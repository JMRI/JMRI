package jmri.jmrit.trainrecord;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.stream.Collectors;

import javax.annotation.Nonnull;

import jmri.Block;
import jmri.InstanceManager;
import jmri.InvokeOnLayoutThread;
import jmri.TrainRecord;
import jmri.TrainRecord.Reason;
import jmri.TrainRecord.SpeedCommand;
import jmri.TrainRecord.TrailEntry;
import jmri.TrainRecordManager;
import jmri.jmrit.trainrecord.TrainTrackingAdvice.Advice;
import jmri.jmrit.trainrecord.TrainTrackingMeasurements.Measurement;
import jmri.jmrit.trainrecord.TrainTrackingWarnings.Warning;
import jmri.util.FileUtil;

/**
 * Writes everything train tracking knows to a text file, to attach to a
 * question or a bug report: each train, where it is and why, its trail,
 * speed commands and history; the Blocks no train explains and those not
 * trusted; the warnings, measurements and advice.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public final class TrainTrackingDiagnostics {

    private TrainTrackingDiagnostics() {
    }

    /**
     * @return the file offered for the diagnostics, in the profile's user
     *         files
     */
    @Nonnull
    public static File defaultFile() {
        return new File(FileUtil.getUserFilesPath(), "traintracking-diagnostics.txt"); // NOI18N
    }

    /**
     * Write the diagnostics.
     *
     * @param file the file, replaced if it exists
     * @throws IOException if it can't be written
     */
    @InvokeOnLayoutThread
    public static void write(@Nonnull File file) throws IOException {
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8))) {
            write(out);
        }
    }

    /**
     * Write the diagnostics.
     *
     * @param out where to
     */
    @InvokeOnLayoutThread
    public static void write(@Nonnull PrintWriter out) {
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        out.println("JMRI train tracking diagnostics, " + java.time.Instant.now()); // NOI18N
        out.println("JMRI " + jmri.Version.name()); // NOI18N
        TrainTrackingSessionRecorder recorder = InstanceManager.getNullableDefault(TrainTrackingSessionRecorder.class);
        File session = recorder == null ? null : recorder.getFile();
        out.println("Session recording: " + (session == null ? "none" : session.getPath())); // NOI18N
        for (TrainRecord r : manager.getRecords()) {
            out.println();
            out.println("Train: " + r.getName()); // NOI18N
            List<jmri.BasicRosterEntry> entries = r.getRosterEntries();
            out.println("  roster entries: " + (entries.isEmpty() ? "none" // NOI18N
                    : entries.stream().map(jmri.BasicRosterEntry::getId).collect(Collectors.joining(", ")))); // NOI18N
            out.println("  detection: " + r.getDetection() + ", length " + r.getHoldingLength() + " mm"); // NOI18N
            out.println("  in: " + names(r.getBlocks()) + (r.isFrontKnown() ? ", front first" : "")); // NOI18N
            out.println("  confidence: " + r.getConfidence() + ": " + TrainRecordReasons.describe(r.getConfidence())); // NOI18N
            for (TrailEntry t : r.getTrail()) {
                Block from = t.getFrom();
                out.println("  trail: " + t.getTime() + " " + t.getBlock().getDisplayName() // NOI18N
                        + (from == null ? "" : " from " + from.getDisplayName()) // NOI18N
                        + (t.getEnd() == null ? "" : " (" + t.getEnd() + ")")); // NOI18N
            }
            for (SpeedCommand c : r.getCommands()) {
                out.println("  command: " + c.getTime() + (c.isRelease() ? " released" // NOI18N
                        : " " + c.getSpeedSetting() + (c.isForward() ? " forward" : " reverse"))); // NOI18N
            }
            for (Reason reason : r.getHistory()) {
                out.println("  history: " + TrainRecordReasons.describe(reason)); // NOI18N
            }
        }
        out.println();
        out.println("Occupied, no train: " + names(manager.getUnexplained())); // NOI18N
        out.println("Detectors not trusted: " + names(manager.getUntrusted())); // NOI18N
        jmri.BlockHolders holders = InstanceManager.getDefault(jmri.BlockHolders.class);
        for (Block b : InstanceManager.getDefault(jmri.BlockManager.class).getNamedBeanSet()) {
            holders.getHoldings(b).stream().map(jmri.BlockHolders.Holding::getDescription).distinct()
                    .forEach(h -> out.println("Held: " + b.getDisplayName() + " by " + h)); // NOI18N
        }
        holders.getWaiting().forEach((train, what) -> out.println("Waiting: " + train + ": " + what)); // NOI18N
        for (Warning w : InstanceManager.getDefault(TrainTrackingWarnings.class).getWarnings()) {
            out.println("Warning: " + w.getTime() + " " + w.getTitle()); // NOI18N
        }
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        for (Measurement m : measurements.getMeasurements()) {
            out.println("Measured: " + m.getBlock().getDisplayName() + " from " + m.getFrom().getDisplayName() // NOI18N
                    + " to " + m.getTo().getDisplayName() + ": " + m.getCrossings() + " crossings, " // NOI18N
                    + Math.round(m.getAverageSpeed()) + " mm/s" // NOI18N
                    + (m.getCompared() == 0 ? "" : ", " + Math.round(m.getAgainstProfile() * 100) // NOI18N
                            + "% of profile over " + m.getCompared())); // NOI18N
        }
        for (Block b : measurements.getDropOutBlocks()) {
            out.println("Drop-outs: " + b.getDisplayName() + ": " + measurements.getDropOuts(b)); // NOI18N
        }
        for (Advice a : InstanceManager.getDefault(TrainTrackingAdvice.class).getAdvice()) {
            out.println("Advice: " + a.getText()); // NOI18N
        }
    }

    private static String names(List<Block> blocks) {
        StringBuilder sb = new StringBuilder();
        for (Block b : blocks) {
            sb.append(sb.length() == 0 ? "" : ", ").append(b.getDisplayName()); // NOI18N
        }
        return sb.length() == 0 ? "none" : sb.toString(); // NOI18N
    }
}
