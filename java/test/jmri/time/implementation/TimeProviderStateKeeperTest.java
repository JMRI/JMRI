package jmri.time.implementation;

import java.io.File;
import java.io.IOException;

import jmri.InstanceManager;
import jmri.ShutDownManager;
import jmri.time.RateSetter;
import jmri.time.TimePreferences;
import jmri.time.TimeProviderManager;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests for {@link TimeProviderStateKeeper}. */
public class TimeProviderStateKeeperTest {

    @TempDir
    File folder;

    private TimePreferences preferences;
    private TimeProviderStateKeeper keeper;

    @Test
    public void testOffDoesNothing() throws IOException {
        storeRate(4.0);
        setRate(1.0);
        keeper.panelFileLoaded();
        assertEquals(1.0, getRate(), "rate unchanged");
        assertFalse(keeper.isRestored(), "not restored");
        assertFalse(keeper.isStoringOnQuit(), "no store on quit");
        assertFalse(keeper.isStoringRegularly(), "no regular store");
    }

    @Test
    public void testNothingIsStoredBeforeAPanelFileLoads() {
        preferences.setStoreStates(true);
        preferences.setStoreStatesRegularly(true);
        assertFalse(keeper.isStoringOnQuit(), "no store on quit");
        assertFalse(keeper.isStoringRegularly(), "no regular store");
        assertEquals(0, shutDownTasks(), "shutdown tasks");
    }

    @Test
    public void testNoFileIsNotARestore() {
        preferences.setStoreStates(true);
        keeper.panelFileLoaded();
        assertFalse(keeper.isRestored(), "nothing to restore");
        assertTrue(keeper.isStoringOnQuit(), "but it is stored for the next session");
    }

    @Test
    public void testRestoresOnlyOnce() throws IOException {
        storeRate(4.0);
        setRate(1.0);
        preferences.setStoreStates(true);
        keeper.panelFileLoaded();
        assertEquals(4.0, getRate(), "restored");
        assertTrue(keeper.isRestored());
        setRate(8.0);
        keeper.panelFileLoaded();
        assertEquals(8.0, getRate(), "not restored again");
    }

    @Test
    public void testStoresOnQuit() {
        preferences.setStoreStates(true);
        keeper.panelFileLoaded();
        keeper.panelFileLoaded();
        assertEquals(1, shutDownTasks(), "one task for two panel files");
        setRate(6.0);
        InstanceManager.getDefault(ShutDownManager.class).getRunnables().get(0).run();
        setRate(1.0);
        assertTrue(new TimeProviderStateFile().load(TimeProviderStateFile.getFile()), "stored");
        assertEquals(6.0, getRate(), "rate at quit");
    }

    @Test
    public void testOptionsApplyImmediately() {
        keeper.panelFileLoaded();
        preferences.setStoreStates(true);
        assertTrue(keeper.isStoringOnQuit(), "store on quit");
        assertFalse(keeper.isStoringRegularly(), "no regular store");
        preferences.setStoreStatesRegularly(true);
        assertTrue(keeper.isStoringRegularly(), "regular store");
        preferences.setStoreStatesOnQuit(false);
        assertFalse(keeper.isStoringOnQuit(), "no store on quit");
        assertEquals(0, shutDownTasks(), "shutdown tasks");
        preferences.setStoreStates(false);
        assertFalse(keeper.isStoringRegularly(), "no regular store");
    }

    @Test
    public void testFailedStoreIsLogged() throws IOException {
        // a folder with this name cannot be replaced, because it is not empty
        File file = TimeProviderStateFile.getFile();
        assertTrue(new File(file, "something").mkdirs());
        keeper.store();
        JUnitAppender.assertErrorMessageStartsWith("Unable to store the time provider states");
    }

    private void storeRate(double rate) throws IOException {
        setRate(rate);
        new TimeProviderStateFile().store(TimeProviderStateFile.getFile());
    }

    private static double getRate() {
        return InstanceManager.getDefault(TimeProviderManager.class).getCurrentTimeProvider().getRate().getRate();
    }

    private static void setRate(double rate) {
        ((RateSetter) InstanceManager.getDefault(TimeProviderManager.class).getCurrentTimeProvider().getRate())
                .setRate(rate);
    }

    private static int shutDownTasks() {
        return InstanceManager.getDefault(ShutDownManager.class).getRunnables().size();
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(folder);
        JUnitUtil.initTimeProviderManager();
        assertTrue(TimeProviderStateFile.getFile().getAbsolutePath().startsWith(folder.getAbsolutePath()),
                "file in the test folder");
        preferences = InstanceManager.getDefault(TimePreferences.class);
        keeper = new TimeProviderStateKeeper();
    }

    @AfterEach
    public void tearDown() {
        keeper.dispose();
        JUnitUtil.tearDown();
    }

}
