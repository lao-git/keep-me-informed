package io.github.laogit.keepmeinformed.web.error;

/**
 * JSON error body returned by every {@code /api} endpoint.
 */
public record ApiError(String code, String message) {
}
