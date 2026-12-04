package jmri.time;

/**
 * Start/stop the time provider.
 * <p>
 * It extends {@link TimeProvider}, so code that has a RunSetter does not cast.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public interface RunSetter extends TimeProvider {

    /**
     * Start the the time provider.
     * @throws UnsupportedOperationException if the clock couldn't be started
     */
    void start() throws UnsupportedOperationException;

    /**
     * Stop the the time provider.
     * @throws UnsupportedOperationException if the clock couldn't be stopped
     */
    void stop() throws UnsupportedOperationException;

    /**
     * Can this time provider be started and stopped?
     * @return true if the clock can be started and stopped, false otherwise
     */
    boolean canSetRun();

}
