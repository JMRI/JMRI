package jmri.time;

/**
 * Start/stop the time provider.
 * <p>
 * The new state can arrive later, for example after hardware replies. Until
 * then, isRunning() returns the old state. Listen for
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
