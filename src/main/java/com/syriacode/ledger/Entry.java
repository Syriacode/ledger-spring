package com.syriacode.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One side of a transfer: minus cents for the sender, plus cents for the receiver. */
@Entity
@Table(name = "entries")
public class Entry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "transfer_id")
    private long transferId;

    @Column(name = "account_id")
    private long accountId;

    private long amount; // cents

    protected Entry() {
    }

    public Entry(long transferId, long accountId, long amount) {
        this.transferId = transferId;
        this.accountId = accountId;
        this.amount = amount;
    }

    public Long getId() {
        return id;
    }

    public long getTransferId() {
        return transferId;
    }

    public long getAccountId() {
        return accountId;
    }

    public long getAmount() {
        return amount;
    }
}
