package com.syriacode.ledger;

import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Turns every exception into {"error": "..."}. */
@RestControllerAdvice
public class ErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(ErrorHandler.class);

    record ErrorBody(String error) {
    }

    @ExceptionHandler(LedgerException.class)
    ResponseEntity<ErrorBody> refused(LedgerException e) {
        return reply(e.getStatus(), e.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorBody> unreadableBody(HttpMessageNotReadableException e) {
        return reply(HttpStatus.BAD_REQUEST, "invalid JSON");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ErrorBody> wrongType(MethodArgumentTypeMismatchException e) {
        return reply(HttpStatus.BAD_REQUEST, e.getName() + " must be a number");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorBody> other(Exception e) {
        // Spring's own errors (unknown URL, wrong method, wrong Content-Type) know their status.
        if (e instanceof ErrorResponse springError) {
            HttpStatusCode status = springError.getStatusCode();
            String reason = HttpStatus.valueOf(status.value()).getReasonPhrase().toLowerCase(Locale.ROOT);
            return ResponseEntity.status(status)
                    .headers(springError.getHeaders())
                    .body(new ErrorBody(reason));
        }
        log.error("unexpected error", e);
        return reply(HttpStatus.INTERNAL_SERVER_ERROR, "internal error");
    }

    private static ResponseEntity<ErrorBody> reply(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ErrorBody(message));
    }
}
