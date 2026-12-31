package com.syriacode.ledger;

import org.springframework.http.HttpStatus;

/** A request the ledger refuses, with the status to answer. Unchecked, so it rolls a transaction back. */
public class LedgerException extends RuntimeException {

    private final HttpStatus status;

    public LedgerException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
