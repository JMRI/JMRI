package jmri.time.implementation;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.util.*;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.time.*;

/**
 * Abstract class for a time provider that always follows another time provider.
 * It gives the values of that time provider and sends its events again. A new
 * time, start and stop go to that time provider too.
 *
 * @since 5.19.2
 */
public abstract class AbstractTimeConsumer extends AbstractTimeProvider
        implements TimeConsumer, TimeSetter, RunSetter {

    private static final Set<String> EVENTS_TO_PASS_ON = Set.of(
            PROPERTY_CHANGE_SECONDS, PROPERTY_CHANGE_MINUTES, PROPERTY_CHANGE_DATETIME,
            PROPERTY_CHANGE_RATE, PROPERTY_CHANGE_RUN, PROPERTY_CHANGE_STATUS);

    // one object, so that the same listener is removed that was added
    private final PropertyChangeListener _followedListener = this::followedChanged;
    // Timebase can read it on any thread
    private volatile TimeProvider _followed;

    /**
     * Creates an instance of AbstractTimeConsumer.
     * The caller must call {@link #startFollowing()} afterwards.
     * @param systemName the system name
     * @param userName   the user name, or null
     * @param followed   the time provider to follow
     */
    protected AbstractTimeConsumer(String systemName, String userName, @Nonnull TimeProvider followed) {
        super(systemName, userName);
        _followed = Objects.requireNonNull(followed);
    }

    /**
     * Get the main time provider if there is no other one.
     * @param timeProvider the time provider, or null
     * @return the time provider, or the main time provider if it is null
     */
    @Nonnull
    protected static TimeProvider getTimeProvider(@CheckForNull TimeProvider timeProvider) {
        return timeProvider != null ? timeProvider
                : InstanceManager.getDefault(TimeProviderManager.class).getTimeProvider();
    }

    /**
     * Start to listen to the time provider that this time provider follows.
     */
    protected void startFollowing() {
        _followed.addPropertyChangeListener(_followedListener);
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public TimeProvider getFollowedTimeProvider() {
        return _followed;
    }

    /**
     * Follow another time provider, and fire an event for each value that is
     * different. Call {@link #checkNoLoop(TimeProvider)} before this.
     * @param newFollowed the time provider to follow
     */
    protected void changeFollowed(@Nonnull TimeProvider newFollowed) {
        changeFollowed(newFollowed, getMessage());
    }

    /**
     * Follow another time provider, as {@link #changeFollowed(TimeProvider)} does.
     * A subclass uses this method if it changes its own message at the same time.
     * @param newFollowed the time provider to follow
     * @param oldMessage  the message before the change, or null
     */
    protected void changeFollowed(@Nonnull TimeProvider newFollowed, @CheckForNull String oldMessage) {
        TimeProvider oldFollowed = _followed;
        if (newFollowed == oldFollowed) {
            fireMessageIfChanged(oldMessage);
            return;
        }
        ZonedDateTime oldTime = getTime();
        double oldRate = getRate().getRate();
        boolean oldRunning = isRunning();
        Status oldStatus = getStatus();

        oldFollowed.removePropertyChangeListener(_followedListener);
        _followed = newFollowed;
        newFollowed.addPropertyChangeListener(_followedListener);

        firePropertyChange(PROPERTY_CHANGE_FOLLOWED, oldFollowed, newFollowed);
        timeIsUpdated(oldTime);
        firePropertyChange(PROPERTY_CHANGE_RATE, oldRate, getRate().getRate());
        firePropertyChange(PROPERTY_CHANGE_RUN, oldRunning, isRunning());
        firePropertyChange(PROPERTY_CHANGE_STATUS, oldStatus, getStatus());
        fireMessageIfChanged(oldMessage);
    }

    /**
     * Fire the message event if the message is not the old one.
     * @param oldMessage the old message, or null
     */
    protected void fireMessageIfChanged(@CheckForNull String oldMessage) {
        // firePropertyChange() also fires when both values are null
        if (!Objects.equals(oldMessage, getMessage())) {
            firePropertyChange(PROPERTY_CHANGE_MESSAGE, oldMessage, getMessage());
        }
    }

    /**
     * Get the time provider at the end, which makes the time.
     * @param timeProvider the time provider to start from
     * @return the generator, or the time provider itself if it makes its own time
     */
    @Nonnull
    protected static TimeProvider getGenerator(@Nonnull TimeProvider timeProvider) {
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

    /**
     * Get the message for a change that a time provider can't make now.
     * If it follows another one, the message also names the generator, which is the cause.
     * @param key          the key of the message, with the name as its parameter
     * @param timeProvider the time provider that can't make the change
     * @return the message
     */
    @Nonnull
    static String getRefusedMessage(@Nonnull String key, @Nonnull TimeProvider timeProvider) {
        String message = Bundle.getMessage(key, timeProvider.getDisplayName());
        TimeProvider generator = getGenerator(timeProvider);
        return generator == timeProvider ? message
                : Bundle.getMessage("BecauseItFollows", message, generator.getDisplayName());
    }

    /**
     * Check that this time provider can follow another one without a loop.
     * The check uses the links that each time provider has now, and not the links
     * that the user can select later.
     * @param newFollowed the time provider to follow
     * @throws JmriTimeProviderLoopException if there would be a loop
     */
    protected void checkNoLoop(@Nonnull TimeProvider newFollowed) throws JmriTimeProviderLoopException {
        if (leadsToThis(newFollowed, Collections.newSetFromMap(new IdentityHashMap<>()))) {
            throw new JmriTimeProviderLoopException(Bundle.getMessage("TimeProviderLoop",
                    getDisplayName(), newFollowed.getDisplayName()));
        }
    }

    private boolean leadsToThis(TimeProvider tp, Set<TimeProvider> visited) {
        if (tp == this) {
            return true;
        }
        if (!(tp instanceof TimeConsumer) || !visited.add(tp)) {
            return false;
        }
        for (TimeProvider next : ((TimeConsumer) tp).getSelectableTimeProviders()) {
            if (leadsToThis(next, visited)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Get the message of this time provider from the message of the time provider
     * that it follows. A subclass with its own message overrides this method.
     * @param followedMessage the message of the time provider that it follows, or null
     * @return the message, or null if there is no message
     */
    @CheckForNull
    protected String toOwnMessage(@CheckForNull String followedMessage) {
        return followedMessage;
    }

    private void followedChanged(PropertyChangeEvent evt) {
        if (PROPERTY_CHANGE_MESSAGE.equals(evt.getPropertyName())) {
            fireMessageIfChanged(toOwnMessage((String) evt.getOldValue()));
        } else if (EVENTS_TO_PASS_ON.contains(evt.getPropertyName())) {
            firePropertyChange(evt.getPropertyName(), evt.getOldValue(), evt.getNewValue());
        }
    }

    /** {@inheritDoc} */
    @Override
    public ZonedDateTime getTime() {
        return _followed.getTime();
    }

    /** {@inheritDoc} */
    @Override
    public Rate getRate() {
        return _followed.getRate();
    }

    /** {@inheritDoc} */
    @Override
    public boolean isRunning() {
        return _followed.isRunning();
    }

    /** {@inheritDoc} */
    @Override
    public Status getStatus() {
        return _followed.getStatus();
    }

    /** {@inheritDoc} */
    @Override
    public String getMessage() {
        return toOwnMessage(_followed.getMessage());
    }

    /** {@inheritDoc} */
    @Override
    public boolean isSupported(ChronoField field) {
        return _followed.isSupported(field);
    }

    /** {@inheritDoc} */
    @Override
    public boolean canSetTime() {
        return _followed instanceof TimeSetter && ((TimeSetter) _followed).canSetTime();
    }

    /** {@inheritDoc} */
    @Override
    public boolean isSettable(ChronoField field) {
        return _followed instanceof TimeSetter && ((TimeSetter) _followed).isSettable(field);
    }

    /** {@inheritDoc} */
    @Override
    public void setTime(LocalTime time) throws IllegalStateException {
        checkCanSetTime();
        ((TimeSetter) _followed).setTime(time);
    }

    /** {@inheritDoc} */
    @Override
    public void setDateTime(ZonedDateTime time) throws IllegalStateException {
        checkCanSetTime();
        ((TimeSetter) _followed).setDateTime(time);
    }

    private void checkCanSetTime() {
        if (!canSetTime()) {
            throw new IllegalStateException(getRefusedMessage("ClockCantSetTime", this));
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean canSetRun() {
        return _followed instanceof RunSetter && ((RunSetter) _followed).canSetRun();
    }

    /** {@inheritDoc} */
    @Override
    public void start() throws IllegalStateException {
        checkCanSetRun();
        ((RunSetter) _followed).start();
    }

    /** {@inheritDoc} */
    @Override
    public void stop() throws IllegalStateException {
        checkCanSetRun();
        ((RunSetter) _followed).stop();
    }

    private void checkCanSetRun() {
        if (!canSetRun()) {
            throw new IllegalStateException(getRefusedMessage("ClockCantStartStop", this));
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean hasStartTime() {
        // the start options belong to the time provider that makes the time
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public ZonedDateTime getStartTime() throws UnsupportedOperationException {
        throw noStartTime();
    }

    /** {@inheritDoc} */
    @Override
    public void setStartTime(ZonedDateTime time) throws UnsupportedOperationException {
        throw noStartTime();
    }

    /** {@inheritDoc} */
    @Override
    public boolean isSetStartTime() {
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public void setSetStartTime(boolean set) throws UnsupportedOperationException {
        throw noStartTime();
    }

    private UnsupportedOperationException noStartTime() {
        return new UnsupportedOperationException(getDisplayName() + " has no start time");
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        _followed.removePropertyChangeListener(_followedListener);
        super.dispose();
    }

}
