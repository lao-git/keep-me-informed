package io.github.laogit.keepmeinformed.review;

/**
 * Signals that an engine could not produce a valid review (network, HTTP, or malformed
 * model output). Callers may fall back to another engine in auto mode.
 */
public class ReviewEngineException extends RuntimeException {

    public ReviewEngineException(String message) {
        super(message);
    }

    public ReviewEngineException(String message, Throwable cause) {
        super(message, cause);
    }
}
