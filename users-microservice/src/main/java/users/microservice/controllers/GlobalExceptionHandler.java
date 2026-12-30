package users.microservice.controllers;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import users.microservice.dto.ApiError;
import users.microservice.dto.ApiResponse;
import users.microservice.exceptions.ConflictException;
import users.microservice.exceptions.ResourceNotFoundException;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger logger = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            HandlerMethodValidationException.class,
            ConstraintViolationException.class
    })
    public ResponseEntity<ApiResponse<Void>> handleValidation(Exception exception) {
        Map<String, String> details = new LinkedHashMap<>();
        if (exception instanceof MethodArgumentNotValidException invalidBody) {
            invalidBody.getBindingResult().getFieldErrors().forEach(error ->
                    details.putIfAbsent(error.getField(), error.getDefaultMessage()));
        } else if (exception instanceof HandlerMethodValidationException invalidMethod) {
            invalidMethod.getParameterValidationResults().forEach(result -> result.getResolvableErrors().forEach(error ->
                    details.putIfAbsent(String.valueOf(result.getMethodParameter().getParameterName()), error.getDefaultMessage())));
        } else if (exception instanceof ConstraintViolationException violations) {
            for (ConstraintViolation<?> violation : violations.getConstraintViolations()) {
                details.putIfAbsent(violation.getPropertyPath().toString(), violation.getMessage());
            }
        }
        return error(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request validation failed", details);
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class,
            IllegalArgumentException.class
    })
    public ResponseEntity<ApiResponse<Void>> handleBadRequest(Exception exception) {
        String message = exception instanceof IllegalArgumentException
                ? exception.getMessage()
                : "Request body or parameter is missing, malformed, or invalid";
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message, Map.of());
    }


    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException exception) {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", exception.getMessage(), Map.of());
    }

    @ExceptionHandler({ConflictException.class, DataIntegrityViolationException.class})
    public ResponseEntity<ApiResponse<Void>> handleConflict(Exception exception) {
        String message = exception instanceof ConflictException
                ? exception.getMessage()
                : "A record conflicts with existing data";
        return error(HttpStatus.CONFLICT, "CONFLICT", message, Map.of());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception exception) {
        logger.error("Unexpected request failure: {}", exception.getClass().getSimpleName());
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "An unexpected error occurred", Map.of());
    }

    private static ResponseEntity<ApiResponse<Void>> error(HttpStatus status,
                                                           String code,
                                                           String message,
                                                           Map<String, String> details) {
        return ResponseEntity.status(status)
                .body(ApiResponse.failure(new ApiError(code, message, details)));
    }
}

