package com.syriacode.ledger;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** HTTP only: read the request, choose the status code. The rules are in LedgerService. */
@RestController
public class LedgerController {

    record AccountRequest(String name) {
    }

    record AccountResponse(long id, String name) {
    }

    record BalanceResponse(long account, long balance) {
    }

    private final LedgerService ledger;

    public LedgerController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    AccountResponse createAccount(@RequestBody AccountRequest request) {
        Account account = ledger.createAccount(request.name());
        return new AccountResponse(account.getId(), account.getName());
    }

    @GetMapping("/accounts/{id}/balance")
    BalanceResponse balance(@PathVariable long id) {
        return new BalanceResponse(id, ledger.balance(id));
    }

    @PostMapping("/transfers")
    ResponseEntity<TransferResult> transfer(
            // Not required here, so that the service answers a missing key with our own message.
            @RequestHeader(name = "Idempotency-Key", required = false) String key,
            @RequestBody TransferRequest request) {
        TransferResult result = ledger.transfer(key, request);
        if (result.replayed()) {
            return ResponseEntity.ok().header("Idempotent-Replayed", "true").body(result);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }
}
