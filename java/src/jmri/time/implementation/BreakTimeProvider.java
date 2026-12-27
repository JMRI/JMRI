package jmri.time.implementation;

import java.util.HashSet;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InvokeOnGuiThread;
import jmri.time.RunSetter;
import jmri.time.TimeConsumer;
import jmri.time.TimeProvider;

/**
 * A time provider that changes between two other time providers, for example the
 * fast time and the computer time when an operating session has a dinner break.
 *
 * @since 5.19.2
 */
public class BreakTimeProvider extends AbstractTimeConsumer {

    // null is the main time provider
    private TimeProvider _normalTimeProvider;
    private TimeProvider _breakTimeProvider;
    private boolean _isBreakActive = false;
    private boolean _isStopOld = false;
    private String _breakMessage;

    /**
     * Creates an instance of BreakTimeProvider.
     * The caller must call {@link #init()} afterwards.
     * @param systemName         the system name
     * @param normalTimeProvider the time provider to follow when there is no
     *                           break, or null for the main time provider
     * @param breakTimeProvider  the time provider to follow in a break, or null
     *                           for the main time provider
     */
    public BreakTimeProvider(String systemName, @CheckForNull TimeProvider normalTimeProvider,
            @CheckForNull TimeProvider breakTimeProvider) {
        super(systemName, null, mainIfNull(normalTimeProvider));
        _normalTimeProvider = normalTimeProvider;
        _breakTimeProvider = breakTimeProvider;
    }

    public BreakTimeProvider init() {
        startFollowing();
        return this;
    }

    /**
     * Get the time provider to follow when there is no break.
     * @return the time provider, or null for the main time provider
     */
    @CheckForNull
    public TimeProvider getNormalTimeProvider() {
        return _normalTimeProvider;
    }

    /**
     * Set the time provider to follow when there is no break.
     * @param timeProvider the time provider, or null for the main time provider
     * @throws IllegalArgumentException if there would be a loop
     */
    @InvokeOnGuiThread
    public void setNormalTimeProvider(@CheckForNull TimeProvider timeProvider) throws IllegalArgumentException {
        checkNoLoop(mainIfNull(timeProvider));
        _normalTimeProvider = timeProvider;
        changeFollowed(getSelected());
    }

    /**
     * Get the time provider to follow in a break.
     * @return the time provider, or null for the main time provider
     */
    @CheckForNull
    public TimeProvider getBreakTimeProvider() {
        return _breakTimeProvider;
    }

    /**
     * Set the time provider to follow in a break.
     * @param timeProvider the time provider, or null for the main time provider
     * @throws IllegalArgumentException if there would be a loop
     */
    @InvokeOnGuiThread
    public void setBreakTimeProvider(@CheckForNull TimeProvider timeProvider) throws IllegalArgumentException {
        checkNoLoop(mainIfNull(timeProvider));
        _breakTimeProvider = timeProvider;
        changeFollowed(getSelected());
    }

    /**
     * Is there a break now?
     * @return true if it follows the break time provider, false if it follows
     *         the normal time provider
     */
    public boolean isBreakActive() {
        return _isBreakActive;
    }

    /**
     * Start or end a break. If {@link #isStopOld()} is true, the time provider
     * that it followed before is stopped. It does not start again automatically.
     * @param active true to start a break, false to end it
     */
    @InvokeOnGuiThread
    public void setBreakActive(boolean active) {
        if (active == _isBreakActive) {
            return;
        }
        TimeProvider oldFollowed = getFollowedTimeProvider();
        changeBreakActive(active);
        if (_isStopOld) {
            stopIfNotInUse(oldFollowed);
        }
    }

    /**
     * Set the break state from a panel file. This stops no time provider.
     * @param active true if there is a break
     */
    @InvokeOnGuiThread
    public void loadBreakActive(boolean active) {
        changeBreakActive(active);
    }

    private void changeBreakActive(boolean active) {
        String oldMessage = getMessage();
        _isBreakActive = active;
        changeFollowed(getSelected(), oldMessage);
    }

    private void stopIfNotInUse(TimeProvider oldFollowed) {
        if (getGenerator(oldFollowed) == getGenerator(getFollowedTimeProvider())
                || !(oldFollowed instanceof RunSetter) || !((RunSetter) oldFollowed).canSetRun()) {
            return;
        }
        try {
            ((RunSetter) oldFollowed).stop();
        } catch (IllegalStateException ex) {
            log.debug("{} cannot stop", oldFollowed.getDisplayName(), ex);
        }
    }

    // the time provider at the end, which makes the time
    private static TimeProvider getGenerator(TimeProvider timeProvider) {
        TimeProvider generator = timeProvider;
        while (generator instanceof TimeConsumer) {
            TimeProvider next = ((TimeConsumer) generator).getFollowedTimeProvider();
            if (next == null) {
                break;
            }
            generator = next;
        }
        return generator;
    }

    private TimeProvider getSelected() {
        return mainIfNull(_isBreakActive ? _breakTimeProvider : _normalTimeProvider);
    }

    /**
     * Is the old time provider stopped when a break starts or ends?
     * @return true if it is stopped, false otherwise
     */
    public boolean isStopOld() {
        return _isStopOld;
    }

    /**
     * Set if the old time provider is stopped when a break starts or ends. If it
     * cannot stop, or if it also gives the new time, it continues to run.
     * @param stopOld true to stop it, false otherwise
     */
    public void setStopOld(boolean stopOld) {
        _isStopOld = stopOld;
    }

    /**
     * Get the message to show in a break.
     * @return the message, or null if there is no message
     */
    @CheckForNull
    public String getBreakMessage() {
        return _breakMessage;
    }

    /**
     * Set the message to show in a break, for example "Dinner break".
     * If the time provider that it follows has a message, that one shows instead.
     * @param message the message, or null for no message
     */
    @InvokeOnGuiThread
    public void setBreakMessage(@CheckForNull String message) {
        String oldMessage = getMessage();
        _breakMessage = message;
        fireMessageIfChanged(oldMessage);
    }

    /** {@inheritDoc} */
    @Override
    protected String toOwnMessage(String followedMessage) {
        return followedMessage == null && _isBreakActive ? _breakMessage : followedMessage;
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public Set<TimeProvider> getSelectableTimeProviders() {
        Set<TimeProvider> timeProviders = new HashSet<>();
        timeProviders.add(mainIfNull(_normalTimeProvider));
        timeProviders.add(mainIfNull(_breakTimeProvider));
        return timeProviders;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BreakTimeProvider.class);

}
