package xyz.mcutils.backend.exception;

import com.clickhouse.client.api.ClickHouseException;
import jakarta.servlet.http.HttpServletResponse;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import xyz.mcutils.backend.model.dto.response.ErrorResponse;

@RestControllerAdvice
@Slf4j
public final class ExceptionControllerAdvice {

    /**
     * Handle a raised exception.
     *
     * @param ex the raised exception
     * @return the error response
     */
    /**
     * Async request took longer than the configured timeout (e.g. slow skin/cape/server lookup).
     * Return 503 so clients can retry; log at WARN since this is an expected condition under load.
     */
    @ExceptionHandler(AsyncRequestTimeoutException.class)
    public ResponseEntity<ErrorResponse> handleAsyncRequestTimeout(AsyncRequestTimeoutException ex, HttpServletResponse response) {
        stripEtag(response);
        log.warn("Async request timed out: {}", ex.getMessage());
        return new ResponseEntity<>(new ErrorResponse(HttpStatus.SERVICE_UNAVAILABLE, "Request timed out. Please try again."), HttpStatus.SERVICE_UNAVAILABLE);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex, HttpServletResponse response) {
        stripEtag(response);
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(fieldError -> fieldError.getDefaultMessage())
                .filter(value -> value != null && !value.isBlank())
                .findFirst()
                .orElse("Invalid request parameters.");
        return ResponseEntity.badRequest().body(new ErrorResponse(HttpStatus.BAD_REQUEST, message));
    }

    /**
     * The event-store reads are the only users of ClickHouse, so a failure there means the store is
     * unreachable or overloaded, not that the request was wrong; 503 tells clients to retry.
     */
    @ExceptionHandler(ClickHouseException.class)
    public ResponseEntity<ErrorResponse> handleClickHouse(ClickHouseException ex, HttpServletResponse response) {
        stripEtag(response);
        log.warn("ClickHouse request failed: {}", ex.getMessage());
        return new ResponseEntity<>(new ErrorResponse(HttpStatus.SERVICE_UNAVAILABLE, "The statistics store is unavailable. Please try again."), HttpStatus.SERVICE_UNAVAILABLE);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> handleException(@NonNull Exception ex, HttpServletResponse response) {
        for (Throwable cause = ex.getCause(); cause != null && cause != cause.getCause(); cause = cause.getCause()) {
            if (cause instanceof ClickHouseException clickHouseException) {
                return handleClickHouse(clickHouseException, response);
            }
        }
        stripEtag(response);
        HttpStatus status = null; // Get the HTTP status
        if (ex instanceof NoResourceFoundException) { // Not found
            status = HttpStatus.NOT_FOUND;
        }
        else if (ex instanceof UnsupportedOperationException) { // Not implemented
            status = HttpStatus.NOT_IMPLEMENTED;
        }
        if (ex.getClass().isAnnotationPresent(ResponseStatus.class)) { // Get from the @ResponseStatus annotation
            status = ex.getClass().getAnnotation(ResponseStatus.class).value();
        }
        String message = ex.getLocalizedMessage(); // Get the error message
        if (message == null) { // Fallback
            message = "An internal error has occurred.";
        }
        // Print the stack trace if no response status is present
        if (status == null) {
            log.error("An internal error has occurred.", ex);
        }
        if (status == null) { // Fallback to 500
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        return new ResponseEntity<>(new ErrorResponse(status, message), status);
    }

    /**
     * Rendering validates its deterministic inputs before checking conditionals, but work done afterwards can
     * still fail. A 200 response's ETag must not survive onto the error, or a client retrying with
     * If-None-Match would be answered 304 instead of seeing the error.
     */
    private static void stripEtag(HttpServletResponse response) {
        response.setHeader(HttpHeaders.ETAG, null);
    }
}