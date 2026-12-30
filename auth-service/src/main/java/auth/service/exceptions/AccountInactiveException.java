package auth.service.exceptions;

import org.springframework.http.HttpStatus;

public class AccountInactiveException extends AuthException {
    public AccountInactiveException(String message) {
        super(message, HttpStatus.FORBIDDEN);
    }
}
