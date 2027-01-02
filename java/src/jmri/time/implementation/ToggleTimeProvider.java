package jmri.time.implementation;

import java.util.HashSet;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InvokeOnGuiThread;
import jmri.time.JmriTimeProviderLoopException;
import jmri.time.RunSetter;
import jmri.time.TimeProvider;

/**
 * A time provider that changes between two other time providers, for example the
 * fast time and the computer time when an operating session has a dinner break.
 *
 * @since 5.19.2
 */
public class ToggleTimeProvider extends AbstractTimeConsumer {

    // null is the main time provider
    private TimeProvider _defaultTimeProvider;
    private TimeProvider _alternateTimeProvider;
    private boolean _isAlternateActive = false;
    private boolean _isStopOld = false;
    private boolean _isRestartStopped = false;
    // the time provider that this toggle stopped at the last change, or null
    private TimeProvider _stoppedTimeProvider;
    private String _alternateMessage;

    /**
     * Creates an instance of ToggleTimeProvider.
     * The caller must call {@link #init()} afterwards.
     * @param systemName            the system name
     * @param defaultTimeProvider   the time provider to follow when the alternate
     *                              is not active, or null for the main time provider
     * @param alternateTimeProvider the time provider to follow when the alternate
     *                              is active, or null for the main time provider
     */
    public ToggleTimeProvider(String systemName, @CheckForNull TimeProvider defaultTimeProvider,
            @CheckForNull TimeProvider alternateTimeProvider) {
        super(systemName, null, getTimeProvider(defaultTimeProvider));
        _defaultTimeProvider = defaultTimeProvider;
        _alternateTimeProvider = alternateTimeProvider;
    }

    public ToggleTimeProvider init() {
        startFollowing();
        return this;
    }

    /**
     * Get the time provider that this toggle follows when the alternate is not active.
     * @return the time provider, or null for the main time provider
     */
    @CheckForNull
    public TimeProvider getDefaultTimeProvider() {
        return _defaultTimeProvider;
    }

    /**
     * Set the time provider that this toggle follows when the alternate is not active.
     * @param timeProvider the time provider, or null for the main time provider
     * @throws JmriTimeProviderLoopException if there would be a loop
     */
    @InvokeOnGuiThread
    public void setDefaultTimeProvider(@CheckForNull TimeProvider timeProvider) throws JmriTimeProviderLoopException {
        checkNoLoop(getTimeProvider(timeProvider));
        _defaultTimeProvider = timeProvider;
        changeFollowed(getSelected());
    }

    /**
     * Get the time provider that this toggle follows when the alternate is active.
     * @return the time provider, or null for the main time provider
     */
    @CheckForNull
    public TimeProvider getAlternateTimeProvider() {
        return _alternateTimeProvider;
    }

    /**
     * Set the time provider that this toggle follows when the alternate is active.
     * @param timeProvider the time provider, or null for the main time provider
     * @throws JmriTimeProviderLoopException if there would be a loop
     */
    @InvokeOnGuiThread
    public void setAlternateTimeProvider(@CheckForNull TimeProvider timeProvider) throws JmriTimeProviderLoopException {
        checkNoLoop(getTimeProvider(timeProvider));
        _alternateTimeProvider = timeProvider;
        changeFollowed(getSelected());
    }

    /**
     * Does this toggle follow the alternate time provider now?
     * @return true if it follows the alternate time provider, false if it
     *         follows the default time provider
     */
    public boolean isAlternateActive() {
        return _isAlternateActive;
    }

    /**
     * Change to the alternate or the default time provider. If {@link #isStopOld()} is true, the time provider
     * that it followed before is stopped. If {@link #isRestartStopped()} is true, it starts again when this
     * toggle changes back to it.
     * @param active true for the alternate time provider, false for the default one
     */
    @InvokeOnGuiThread
    public void setAlternateActive(boolean active) {
        if (active == _isAlternateActive) {
            return;
        }
        TimeProvider oldFollowed = getFollowedTimeProvider();
        TimeProvider stoppedBefore = _stoppedTimeProvider;
        _stoppedTimeProvider = null;
        changeAlternateActive(active);
        if (_isStopOld) {
            stopIfNotInUse(oldFollowed);
        }
        if (_isRestartStopped && stoppedBefore == getFollowedTimeProvider()) {
            restart(stoppedBefore);
        }
    }

    /**
     * Set the active time provider from a panel file. This stops no time provider.
     * @param active true for the alternate time provider, false for the default one
     */
    @InvokeOnGuiThread
    public void loadAlternateActive(boolean active) {
        changeAlternateActive(active);
    }

    private void changeAlternateActive(boolean active) {
        String oldMessage = getMessage();
        _isAlternateActive = active;
        changeFollowed(getSelected(), oldMessage);
    }

    private void stopIfNotInUse(TimeProvider oldFollowed) {
        if (getGenerator(oldFollowed) == getGenerator(getFollowedTimeProvider())
                || !(oldFollowed instanceof RunSetter) || !((RunSetter) oldFollowed).canSetRun()) {
            return;
        }
        boolean wasRunning = oldFollowed.isRunning();
        try {
            ((RunSetter) oldFollowed).stop();
            if (wasRunning) {
                _stoppedTimeProvider = oldFollowed;
            }
        } catch (IllegalStateException ex) {
            log.debug("{} cannot stop", oldFollowed.getDisplayName(), ex);
        }
    }

    private void restart(TimeProvider stopped) {
        // the user can start it before this toggle changes back
        if (stopped.isRunning() || !((RunSetter) stopped).canSetRun()) {
            return;
        }
        try {
            ((RunSetter) stopped).start();
        } catch (IllegalStateException ex) {
            log.debug("{} cannot start", stopped.getDisplayName(), ex);
        }
    }

    private TimeProvider getSelected() {
        return getTimeProvider(_isAlternateActive ? _alternateTimeProvider : _defaultTimeProvider);
    }

    /**
     * Is the old time provider stopped when this toggle changes to the other one?
     * @return true if it is stopped, false otherwise
     */
    public boolean isStopOld() {
        return _isStopOld;
    }

    /**
     * Set if the old time provider is stopped when this toggle changes to the other
     * one. If it cannot stop, or if it also gives the new time, it continues to run.
     * @param stopOld true to stop it, false otherwise
     */
    public void setStopOld(boolean stopOld) {
        _isStopOld = stopOld;
    }

    /**
     * Does a time provider that this toggle stopped start again when this toggle
     * changes back to it?
     * @return true if it starts again, false if the user must start it
     */
    public boolean isRestartStopped() {
        return _isRestartStopped;
    }

    /**
     * Set if a time provider that this toggle stopped starts again when this toggle
     * changes back to it. A time provider that was already stopped does not start.
     * This has no effect if {@link #isStopOld()} is false.
     * @param restartStopped true to start it again, false otherwise
     */
    public void setRestartStopped(boolean restartStopped) {
        _isRestartStopped = restartStopped;
    }

    /**
     * Get the message to show when the alternate is active.
     * @return the message, or null if there is no message
     */
    @CheckForNull
    public String getAlternateMessage() {
        return _alternateMessage;
    }

    /**
     * Set the message to show when the alternate is active, for example "Dinner break".
     * If the time provider that it follows has a message, that one shows instead.
     * @param message the message, or null for no message
     */
    @InvokeOnGuiThread
    public void setAlternateMessage(@CheckForNull String message) {
        String oldMessage = getMessage();
        _alternateMessage = message;
        fireMessageIfChanged(oldMessage);
    }

    /** {@inheritDoc} */
    @Override
    protected String toOwnMessage(String followedMessage) {
        return followedMessage == null && _isAlternateActive ? _alternateMessage : followedMessage;
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public Set<TimeProvider> getSelectableTimeProviders() {
        Set<TimeProvider> timeProviders = new HashSet<>();
        timeProviders.add(getTimeProvider(_defaultTimeProvider));
        timeProviders.add(getTimeProvider(_alternateTimeProvider));
        return timeProviders;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ToggleTimeProvider.class);

}
