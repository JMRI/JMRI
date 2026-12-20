package jmri.time.implementation;

import java.beans.PropertyChangeListener;
import java.io.File;
import java.io.IOException;
import java.util.TimerTask;

import jmri.Disposable;
import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.InvokeOnGuiThread;
import jmri.ShutDownManager;
import jmri.ShutDownTask;
import jmri.implementation.AbstractShutDownTask;
import jmri.time.TimePreferences;
import jmri.time.implementation.configurexml.TimeProviderStateFile;
import jmri.util.TimerUtil;

/**
 * Keeps the state of the time providers from one session to the next, if
 * {@link TimePreferences#isStoreStates()} is true.
 * <p>
 * The state is restored one time, when the first panel file loads. Before that,
 * nothing is stored. Otherwise, a session without a panel file would replace the
 * stored state.
 *
 * @since 5.19.2
 */
public class TimeProviderStateKeeper implements InstanceManagerAutoDefault, Disposable {

    private static final long MILLISECONDS_PER_MINUTE = 60_000;

    private final TimePreferences preferences = InstanceManager.getDefault(TimePreferences.class);
    private final PropertyChangeListener preferencesListener = evt -> updateStoring();
    private boolean panelFileLoaded = false;
    private boolean restored = false;
    private ShutDownTask quitTask = null;
    private TimerTask regularTask = null;

    /**
     * Restore the state if this is the first panel file, and then start to store
     * it. Call this after the time providers are loaded.
     */
    @InvokeOnGuiThread
    public void panelFileLoaded() {
        if (panelFileLoaded) {
            return;
        }
        panelFileLoaded = true;
        if (preferences.isStoreStates()) {
            restored = new TimeProviderStateFile().load(TimeProviderStateFile.getFile());
        }
        preferences.addPropertyChangeListener(preferencesListener);
        updateStoring();
    }

    /**
     * Is the state restored from the file in this session?
     *
     * @return true if the state is restored, false otherwise
     */
    public boolean isRestored() {
        return restored;
    }

    // start or stop the tasks, as the preferences say
    private void updateStoring() {
        stopStoring();
        if (!preferences.isStoreStates()) {
            return;
        }
        if (preferences.isStoreStatesOnQuit()) {
            quitTask = new AbstractShutDownTask("Store time provider states") { // NOI18N
                @Override
                public void run() {
                    store();
                }
            };
            InstanceManager.getDefault(ShutDownManager.class).register(quitTask);
        }
        if (preferences.isStoreStatesRegularly()) {
            long period = preferences.getStoreStatesMinutes() * MILLISECONDS_PER_MINUTE;
            regularTask = TimerUtil.scheduleOnGUIThread(new TimerTask() {
                @Override
                public void run() {
                    store();
                }
            }, period, period);
        }
    }

    private void stopStoring() {
        if (quitTask != null) {
            InstanceManager.getDefault(ShutDownManager.class).deregister(quitTask);
            quitTask = null;
        }
        if (regularTask != null) {
            regularTask.cancel();
            regularTask = null;
        }
    }

    // package-private so tests can check which options are on
    boolean isStoringOnQuit() {
        return quitTask != null;
    }

    // package-private so tests can check which options are on
    boolean isStoringRegularly() {
        return regularTask != null;
    }

    // synchronized, because JMRI can quit during a regular store
    synchronized void store() {
        File file = TimeProviderStateFile.getFile();
        try {
            new TimeProviderStateFile().store(file);
        } catch (IOException ex) {
            log.error("Unable to store the time provider states in {}", file, ex);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        preferences.removePropertyChangeListener(preferencesListener);
        stopStoring();
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TimeProviderStateKeeper.class);

}
