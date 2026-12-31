package com.syriacode.ledger;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;

/** The ledger's rules. */
@Service
public class LedgerService {

    private final AccountRepository accounts;
    private final EntryRepository entries;
    private final TransferRepository transfers;

    public LedgerService(AccountRepository accounts, EntryRepository entries, TransferRepository transfers) {
        this.accounts = accounts;
        this.entries = entries;
        this.transfers = transfers;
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

    @Transactional
    public TransferResult transfer(String key, TransferRequest request) {
        validate(key, request);

        // 1. Lock both accounts, lowest id first.
        List<Account> locked = accounts.lockAll(List.of(request.from(), request.to()));
        if (locked.size() != 2) {
            throw new LedgerException(HttpStatus.NOT_FOUND, "account not found");
        }

        // 2. A key we have seen: replay it, or refuse it. No money moves.
        Optional<Transfer> earlier = transfers.findByIdempotencyKey(key);
        if (earlier.isPresent()) {
            if (!earlier.get().matches(request)) {
                throw keyReused();
            }
            return TransferResult.of(earlier.get(), true);
        }

        // 3. The sender needs enough money, unless it is "external".
        Account sender = locked.get(0).getId() == request.from() ? locked.get(0) : locked.get(1);
        if (!sender.isAllowNegative() && entries.balanceOf(request.from()) < request.amount()) {
            throw new LedgerException(HttpStatus.CONFLICT, "insufficient funds");
        }

        // 4. Write the transfer and its two entries, which add up to zero.
        Transfer saved = saveTransfer(key, request);
        entries.save(new Entry(saved.getId(), request.from(), -request.amount()));
        entries.save(new Entry(saved.getId(), request.to(), request.amount()));
        return TransferResult.of(saved, false);
    }

    private void validate(String key, TransferRequest request) {
        if (key == null || key.isBlank()) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "an idempotency key is required");
        }
        if (request.amount() <= 0) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "amount must be greater than zero");
        }
        if (request.from() == request.to()) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "from and to must be different accounts");
        }
    }

    private LedgerException keyReused() {
        return new LedgerException(HttpStatus.UNPROCESSABLE_CONTENT,
                "idempotency key was already used for a different request");
    }

    private Transfer saveTransfer(String key, TransferRequest request) {
        try {
            // Flush now, so a taken key fails here and not later at commit.
            return transfers.saveAndFlush(new Transfer(key, request));
        } catch (DataIntegrityViolationException e) {
            // Another request with this key, for other accounts, got there first.
            throw keyReused();
        }
    }
}
