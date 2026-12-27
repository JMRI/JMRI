package jmri.time;

/**
 * Thrown when a time provider can't follow another one, because there would be a loop.
 *
 * @since 5.19.2
 */
public class JmriTimeProviderLoopException extends IllegalArgumentException {

    /**
     * Creates an instance of JmriTimeProviderLoopException.
     * @param message the message, which names the time providers
     */
    public JmriTimeProviderLoopException(String message) {
        super(message);
    }

}
