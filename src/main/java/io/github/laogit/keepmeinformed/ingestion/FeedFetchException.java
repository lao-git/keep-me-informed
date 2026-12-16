package io.github.laogit.keepmeinformed.ingestion;

import io.github.laogit.keepmeinformed.common.Texts;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/**
 * A feed could not be fetched or parsed. The message is short and free of stack
 * details because it is stored as the feed's last fetch message and shown in the UI.
 */
public class FeedFetchException extends RuntimeException {

    private static final int MAX_CONCISE_MESSAGE_LENGTH = 240;

    public FeedFetchException(String message) {
        super(message);
    }

    public FeedFetchException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * Flattens an exception chain into one short, single-line reason.
     */
    static String conciseMessage(Throwable throwable) {
        if (throwable == null) {
            return "Unknown error";
        }
        Throwable current = throwable;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        String message = current.getMessage();
        if (message == null || message.isBlank()) {
            message = current.getClass().getSimpleName();
        }
        return Texts.truncate(message.replaceAll("\\s+", " "), MAX_CONCISE_MESSAGE_LENGTH);
    }
}
