package com.syriacode.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One row of the accounts table. There is no balance field: a balance is the sum of entries. */
@Entity
@Table(name = "accounts")
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY) // Postgres makes the id (BIGSERIAL)
    private Long id;

    private String name;

    @Column(name = "allow_negative")
    private boolean allowNegative;

    /** For JPA: it makes an empty object first, then fills it from the row. */
    protected Account() {
    }

    public Account(String name) {
        this.name = name;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public boolean isAllowNegative() {
        return allowNegative;
    }
}
