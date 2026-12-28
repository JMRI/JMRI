package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jmri.Block;
import jmri.BlockHolders;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for {@link HeldTrackHistory}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class HeldTrackHistoryTest {

    private final Map<Block, String> by = new HashMap<>();
    private final Map<String, String> waits = new HashMap<>();
    private final BlockHolders.Source source = new BlockHolders.Source() {
        @Override
        public List<BlockHolders.Holding> getHoldings(Block track) {
            String h = by.get(track);
            return h == null ? List.of() : List.of(new BlockHolders.Holding(h, BlockHolders.Kind.OTHER, h));
        }

        @Override
        public Map<String, String> getWaiting() {
            return waits;
        }
    };

    /** Two trains that take a Block each, then wait for each other's. */
    @Test
    public void testSaysHowTrainsCameToWaitForEachOther(@TempDir File dir) throws IOException {
        Block one = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        Block two = InstanceManager.getDefault(BlockManager.class).provideBlock("IB2");
        InstanceManager.getDefault(BlockHolders.class).addSource(source);
        File file = new File(dir, "held.txt");
        ThreadingUtil.runOnGUI(() -> {
            by.put(one, "Express");
            HeldTrackHistory h;
            try {
                h = new HeldTrackHistory(file);
            } catch (IOException ex) {
                throw new java.io.UncheckedIOException(ex);
            }
            by.put(two, "Goods");
            waits.put("Express", "IB2");
            h.look();
            h.look(); // nothing new
            waits.put("Goods", "IB1");
            h.look();
            by.put(one, "Goods");
            waits.clear();
            h.stop();
        });
        List<String> lines = Files.readAllLines(file.toPath());
        assertTrue(lines.get(0).startsWith("# JMRI held track, "), lines.get(0));
        assertEquals(List.of("IB1: taken by Express", "IB2: taken by Goods", "Express waits: IB2", "Goods waits: IB1",
                "IB1: let go by Express", "IB1: taken by Goods", "Express no longer waits", "Goods no longer waits"),
                lines.stream().skip(1).map(l -> l.substring(14)).collect(Collectors.toList()));
        assertTrue(lines.get(1).matches("\\d\\d:\\d\\d:\\d\\d\\.\\d\\d\\d  .*"), lines.get(1));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
    }

    @AfterEach
    public void tearDown() {
        InstanceManager.getDefault(BlockHolders.class).removeSource(source);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
