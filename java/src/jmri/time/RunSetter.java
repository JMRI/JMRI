package jmri.time;

/**
 * Start/stop the time provider.
 * <p>
 * It extends {@link TimeProvider}, so a cast to TimeProvider is not necessary.
 * <p>
 * The new state can arrive later, for example when hardware replies.
 * Until then, isRunning() returns the old state. The new state comes with
 * {@link TimeProvider#PROPERTY_CHANGE_RUN}.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public interface RunSetter extends TimeProvider {

    /**
     * Start the time provider.
     * @throws IllegalStateException if canSetRun() returns false
     */
    void start() throws IllegalStateException;

    /**
     * Stop the time provider.
     * @throws IllegalStateException if canSetRun() returns false
     */
    void stop() throws IllegalStateException;

    /**
     * Can this time provider be started and stopped?
     * @return true if the clock can be started and stopped, false otherwise
     */
    boolean canSetRun();

}
