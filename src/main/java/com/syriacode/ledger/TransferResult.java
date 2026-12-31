package com.syriacode.ledger;

/** The reply to a transfer. replayed means the key was seen before and no money moved this time. */
public record TransferResult(long id, long from, long to, long amount, boolean replayed) {

    public static TransferResult of(Transfer transfer, boolean replayed) {
        return new TransferResult(transfer.getId(), transfer.getFromAccount(), transfer.getToAccount(),
                transfer.getAmount(), replayed);
    }
}
