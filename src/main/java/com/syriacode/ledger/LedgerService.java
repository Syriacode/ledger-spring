package com.syriacode.ledger;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** The ledger's rules. */
@Service
public class LedgerService {

    private final AccountRepository accounts;
    private final EntryRepository entries;

    public LedgerService(AccountRepository accounts, EntryRepository entries) {
        this.accounts = accounts;
        this.entries = entries;
    }

    public Account createAccount(String name) {
        if (name == null || name.isBlank()) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "name is required");
        }
        try {
            // Don't look first: two requests could both see "free". The UNIQUE column decides.
            return accounts.saveAndFlush(new Account(name));
        } catch (DataIntegrityViolationException e) {
            throw new LedgerException(HttpStatus.CONFLICT, "an account with that name already exists");
        }
    }

    public long balance(long accountId) {
        if (!accounts.existsById(accountId)) {
            throw new LedgerException(HttpStatus.NOT_FOUND, "account not found");
        }
        return entries.balanceOf(accountId);
    }
}
