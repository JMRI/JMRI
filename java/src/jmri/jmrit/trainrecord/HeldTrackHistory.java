package jmri.jmrit.trainrecord;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nonnull;
import javax.swing.Timer;

import jmri.Block;
import jmri.BlockHolders;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.InvokeOnLayoutThread;

/**
 * Writes who took and let go of each Block's track, and which train waited for
 * what, to a text file while a session is recorded, so that trains found
 * waiting for each other can be traced back to how they came to.
 * <p>
 * It reads what {@link BlockHolders} says of every Block twice a second, so
 * track held for less than that may be missed. Each line has the time, then:
 * <pre>
 * 14:02:11.504  Platform 2: taken by Section Platform 2 (Dispatcher)
 * 14:02:40.010  Goods waits: Section Platform 2: Section Platform 2 (Dispatcher)
 * 14:03:05.511  Platform 2: let go by Section Platform 2 (Dispatcher)
 * 14:03:06.012  Goods no longer waits
 * </pre>
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
final class HeldTrackHistory {

    /** How often the Blocks are looked at, ms. */
    static final int INTERVAL_MS = 500;

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS"); // NOI18N

    private final PrintWriter out;
    private final Timer timer = new Timer(INTERVAL_MS, e -> look());
    private Map<Block, Set<String>> held = new LinkedHashMap<>();
    private Map<String, String> waiting = new LinkedHashMap<>();

    /**
     * Start writing.
     *
     * @param file the file, replaced if it exists
     * @throws IOException if it can't be written
     */
    @InvokeOnLayoutThread
    HeldTrackHistory(@Nonnull File file) throws IOException {
        out = new PrintWriter(Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8));
        out.println("# JMRI held track, " + java.time.Instant.now()); // NOI18N
        look();
        timer.start();
    }

    /** Write what has changed since the last look. */
    @InvokeOnLayoutThread
    void look() {
        String time = LocalTime.now().format(TIME) + "  "; // NOI18N
        BlockHolders holders = InstanceManager.getDefault(BlockHolders.class);
        Map<Block, Set<String>> now = new LinkedHashMap<>();
        for (Block b : InstanceManager.getDefault(BlockManager.class).getNamedBeanSet()) {
            Set<String> by = new LinkedHashSet<>();
            holders.getHoldings(b).forEach(h -> by.add(h.getDescription()));
            if (!by.isEmpty()) {
                now.put(b, by);
            }
        }
        // what was let go of first: another may have taken it since
        held.forEach((b, before) -> before.stream().filter(h -> !now.getOrDefault(b, Set.of()).contains(h))
                .forEach(h -> out.println(time + b.getDisplayName() + ": let go by " + h))); // NOI18N
        now.forEach((b, by) -> by.stream().filter(h -> !held.getOrDefault(b, Set.of()).contains(h))
                .forEach(h -> out.println(time + b.getDisplayName() + ": taken by " + h))); // NOI18N
        held = now;

        Map<String, String> waits = holders.getWaiting();
        waiting.keySet().stream().filter(t -> !waits.containsKey(t))
                .forEach(t -> out.println(time + t + " no longer waits")); // NOI18N
        waits.forEach((t, what) -> {
            if (!what.equals(waiting.get(t))) {
                out.println(time + t + " waits: " + what); // NOI18N
            }
        });
        waiting = waits;
        out.flush(); // so that it is all there if JMRI is killed
    }

    /** Stop writing, and close the file. */
    @InvokeOnLayoutThread
    void stop() {
        timer.stop();
        look();
        out.close();
    }
}
