package auth.service.exceptions;

import org.springframework.http.HttpStatus;

public class TooManyRequestsException extends AuthException {

    private final long retryAfterSeconds;

    public TooManyRequestsException(String message) {
        this(message, 0L);
    }

    public TooManyRequestsException(String message, long retryAfterSeconds) {
        super(message, HttpStatus.TOO_MANY_REQUESTS);
        this.retryAfterSeconds = Math.max(0L, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
