package com.syriacode.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One row of the transfers table. Its two entries are in the entries table. */
@Entity
@Table(name = "transfers")
public class Transfer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "idempotency_key")
    private String idempotencyKey;

    // Not "from" and "to": "from" is a reserved word in JPQL.
    @Column(name = "from_account")
    private long fromAccount;

    @Column(name = "to_account")
    private long toAccount;

    private long amount; // cents

    protected Transfer() {
    }

    public Transfer(String idempotencyKey, TransferRequest request) {
        this.idempotencyKey = idempotencyKey;
        this.fromAccount = request.from();
        this.toAccount = request.to();
        this.amount = request.amount();
    }

    /** Is this the same payment as the request? Used when a key comes a second time. */
    public boolean matches(TransferRequest request) {
        return fromAccount == request.from() && toAccount == request.to() && amount == request.amount();
    }

    public Long getId() {
        return id;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public long getFromAccount() {
        return fromAccount;
    }

    public long getToAccount() {
        return toAccount;
    }

    public long getAmount() {
        return amount;
    }
}
