package com.syriacode.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

/** The ledger's rules against a real Postgres. All tests share it, so each makes its own accounts and keys. */
@SpringBootTest
@Import(TestDatabases.class)
class LedgerServiceTest {

    @Autowired
    LedgerService ledger;

    @Autowired
    JdbcTemplate sql;

    private long newAccount() {
        return ledger.createAccount("account-" + UUID.randomUUID()).getId();
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private long fundedAccount(long cents) {
        long external = sql.queryForObject("select id from accounts where name = 'external'", Long.class);
        long account = newAccount();
        ledger.transfer(newKey(), new TransferRequest(external, account, cents));
        return account;
    }

    /** How many transfer and entry rows touch this account. */
    private long rowsFor(long account) {
        return sql.queryForObject(
                "select (select count(*) from transfers where from_account = ? or to_account = ?) "
                        + "+ (select count(*) from entries where account_id = ?)",
                Long.class, account, account, account);
    }

    private static void assertRefused(HttpStatus status, String message, ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(LedgerException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(status))
                .hasMessage(message);
    }

    /** Runs the task on many threads that all start at the same moment. */
    private static <T> List<Future<T>> atOnce(int threads, Callable<T> task) throws InterruptedException {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<T>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
            return results;
        }
    }

    @Test
    void movesMoneyFromOneAccountToAnother() {
        long alice = fundedAccount(10_000);
        long bob = newAccount();

        TransferResult result = ledger.transfer(newKey(), new TransferRequest(alice, bob, 2_500));

        assertThat(result.replayed()).isFalse();
        assertThat(ledger.balance(alice)).isEqualTo(7_500);
        assertThat(ledger.balance(bob)).isEqualTo(2_500);
    }

    @Test
    void refusesAnOverdraftAndWritesNothing() {
        long alice = fundedAccount(1_000);
        long bob = newAccount();
        long aliceRows = rowsFor(alice);

        assertRefused(HttpStatus.CONFLICT, "insufficient funds",
                () -> ledger.transfer(newKey(), new TransferRequest(alice, bob, 1_001)));

        assertThat(rowsFor(alice)).isEqualTo(aliceRows);
        assertThat(rowsFor(bob)).isZero();
    }

    @Test
    void refusesBadRequests() {
        long alice = fundedAccount(1_000);
        long bob = newAccount();
        TransferRequest good = new TransferRequest(alice, bob, 100);

        for (String key : new String[] {null, "  "}) {
            assertRefused(HttpStatus.BAD_REQUEST, "an idempotency key is required",
                    () -> ledger.transfer(key, good));
        }
        for (long amount : new long[] {0, -100}) {
            assertRefused(HttpStatus.BAD_REQUEST, "amount must be greater than zero",
                    () -> ledger.transfer(newKey(), new TransferRequest(alice, bob, amount)));
        }
        assertRefused(HttpStatus.BAD_REQUEST, "from and to must be different accounts",
                () -> ledger.transfer(newKey(), new TransferRequest(alice, alice, 100)));
        assertRefused(HttpStatus.NOT_FOUND, "account not found",
                () -> ledger.transfer(newKey(), new TransferRequest(alice, 999_999, 100)));

        assertThat(ledger.balance(alice)).isEqualTo(1_000);
        assertThat(rowsFor(bob)).isZero();
    }

    @Test
    void theSameKeyMovesMoneyOnceEvenWhenNothingIsLeft() {
        long alice = fundedAccount(2_500);
        long bob = newAccount();
        String key = newKey();
        TransferRequest request = new TransferRequest(alice, bob, 2_500);

        TransferResult first = ledger.transfer(key, request);
        TransferResult again = ledger.transfer(key, request);

        assertThat(again.replayed()).isTrue();
        assertThat(again.id()).isEqualTo(first.id());
        assertThat(ledger.balance(alice)).isZero();
        assertThat(ledger.balance(bob)).isEqualTo(2_500);
    }

    @Test
    void refusesAKeyReusedForAnotherAmount() {
        long alice = fundedAccount(10_000);
        long bob = newAccount();
        String key = newKey();
        ledger.transfer(key, new TransferRequest(alice, bob, 2_500));

        assertRefused(HttpStatus.UNPROCESSABLE_CONTENT, "idempotency key was already used for a different request",
                () -> ledger.transfer(key, new TransferRequest(alice, bob, 9_000)));

        assertThat(ledger.balance(alice)).isEqualTo(7_500);
    }

    @Test
    void everyTransfersEntriesAddUpToZero() {
        long alice = fundedAccount(10_000);
        long bob = newAccount();
        ledger.transfer(newKey(), new TransferRequest(alice, bob, 2_500));
        ledger.transfer(newKey(), new TransferRequest(bob, alice, 700));

        Long unbalanced = sql.queryForObject(
                "select count(*) from (select t.id from transfers t left join entries e on e.transfer_id = t.id "
                        + "group by t.id having count(e.id) <> 2 or sum(e.amount) <> 0) as wrong",
                Long.class);

        assertThat(unbalanced).isZero();
    }

    @Test
    void tenRetriesAtOnceMoveMoneyOnce() throws Exception {
        long alice = fundedAccount(10_000);
        long bob = newAccount();
        String key = newKey();
        TransferRequest request = new TransferRequest(alice, bob, 2_500);

        List<TransferResult> results = new ArrayList<>();
        for (Future<TransferResult> future : atOnce(10, () -> ledger.transfer(key, request))) {
            results.add(future.get()); // fails the test if any retry was refused
        }

        assertThat(results).extracting(TransferResult::id).containsOnly(results.get(0).id());
        assertThat(results).filteredOn(result -> !result.replayed()).hasSize(1);
        assertThat(ledger.balance(alice)).isEqualTo(7_500);
        assertThat(ledger.balance(bob)).isEqualTo(2_500);
    }

    @Test
    void twentyPaymentsAtOnceCannotOverdraw() throws Exception {
        long alice = fundedAccount(5_000);
        long bob = newAccount();

        List<Future<TransferResult>> futures =
                atOnce(20, () -> ledger.transfer(newKey(), new TransferRequest(alice, bob, 1_000)));

        int succeeded = 0;
        for (Future<TransferResult> future : futures) {
            try {
                future.get();
                succeeded++;
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(LedgerException.class).hasMessage("insufficient funds");
            }
        }
        assertThat(succeeded).isEqualTo(5);
        assertThat(ledger.balance(alice)).isZero();
        assertThat(ledger.balance(bob)).isEqualTo(5_000);
    }
}
