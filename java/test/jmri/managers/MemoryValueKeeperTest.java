package jmri.managers;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;

import jmri.InstanceManager;
import jmri.Memory;
import jmri.MemoryManager;
import jmri.ShutDownManager;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for MemoryValueKeeper.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class MemoryValueKeeperTest {

    @Test
    public void testKeptValuesSavedAndPutBack(@TempDir File folder) throws IOException {
        MemoryManager mm = InstanceManager.getDefault(MemoryManager.class);
        Memory rate = mm.provideMemory("IMRATE");
        Memory train = mm.provideMemory("IMTRAIN");
        Memory empty = mm.provideMemory("IMEMPTY");
        Memory other = mm.provideMemory("IMOTHER");
        Memory notText = mm.provideMemory("IMOBJ");
        rate.setValue("4");
        train.setValue("Goods, \"fast\"");
        other.setValue("left alone");
        notText.setValue(Integer.valueOf(3));
        for (Memory m : new Memory[]{rate, train, empty, notText}) {
            m.setProperty(MemoryValueKeeper.KEEP_VALUE, true);
        }

        File f = new File(folder, MemoryValueKeeper.FILE_NAME);
        assertEquals(3, MemoryValueKeeper.save(f), "text and empty values kept");
        JUnitAppender.assertWarnMessage("Memory IMOBJ has a value that is not text, so it is not kept");

        rate.setValue("1");
        train.setValue(null);
        empty.setValue("x");
        other.setValue("changed");
        assertEquals(3, MemoryValueKeeper.restore(f));
        assertEquals("4", rate.getValue());
        assertEquals("Goods, \"fast\"", train.getValue());
        assertNull(empty.getValue(), "an empty value puts back none");
        assertEquals("changed", other.getValue(), "a Memory not marked Keep Value is left alone");
        assertEquals(0, MemoryValueKeeper.restore(new File(folder, "none.csv")), "no file, nothing put back");
    }

    @Test
    public void testMarkingAMemorySavesAtShutDown() {
        Memory m = InstanceManager.getDefault(MemoryManager.class).provideMemory("IMKEEP");
        int before = InstanceManager.getDefault(ShutDownManager.class).getRunnables().size();
        m.setProperty(MemoryValueKeeper.KEEP_VALUE, true);
        assertEquals(before + 1, InstanceManager.getDefault(ShutDownManager.class).getRunnables().size(),
                "once a Memory is marked, the values are saved at shutdown");
        assertTrue(InstanceManager.getDefault(MemoryManager.class).getKnownBeanProperties().stream()
                .anyMatch(d -> d.propertyKey.equals(MemoryValueKeeper.KEEP_VALUE)), "a Memory Table column");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(folder));
    }

    @AfterEach
    public void tearDown() {
        MemoryValueKeeper.stopSavingAtShutDown();
        JUnitUtil.tearDown();
    }
}
