package com.syriacode.ledger;

/** The body of POST /transfers: two account ids and an amount in cents. */
public record TransferRequest(long from, long to, long amount) {
}
