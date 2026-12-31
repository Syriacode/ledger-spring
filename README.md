# ledger-spring

A double-entry payments ledger in Java and Spring Boot, with a MongoDB audit log.

Part of my [learning roadmap](https://github.com/Syriacode/Mini-Blockchain/blob/main/ROADMAP.md).

| | |
|---|---|
| Language | Java 21, Spring Boot 4.2 |
| Claude Code technique practiced | **custom subagent** that reviews Java for transaction bugs |

## What it does

- Moves money in integer cents: each transfer writes two entries that add up to zero.
- A balance isn't stored: it's the sum of an account's entries, kept in Postgres.
- Idempotency keys stop a retry from paying twice, and row locks stop double spending.
- Every request also goes to an audit log in MongoDB (a port of my [Go ledger](https://github.com/Syriacode/payments-ledger), plus this log).

## Layers

```text
 HTTP request
     │
     ▼
 AuditFilter            sees every request, writes to MongoDB afterwards
     │
     ▼
 LedgerController       HTTP only: read the JSON, choose the status code
     │
     ▼
 LedgerService          the rules: locks, keys, balances. @Transactional lives here.
     │
     ▼
 …Repository            the database: one small interface per table
     │
     ▼
 Postgres
```

## Run it

You need Java 21 and Docker.

```bash
docker compose up -d --wait   # Postgres on 5435, MongoDB on 27018
./mvnw spring-boot:run        # http://localhost:8080
./mvnw test                   # starts its own throwaway databases, no compose needed
```

With the app running, in a second window. The ids assume a fresh database, where 1 is the `external` account that money
comes in from. If yours differ, use the ids the first two commands return.

```bash
J="Content-Type: application/json"
curl -s -X POST localhost:8080/accounts -H "$J" -d '{"name": "alice"}'; echo
curl -s -X POST localhost:8080/accounts -H "$J" -d '{"name": "bob"}'; echo

pay() { curl -s -w '  [%{http_code}]\n' -X POST localhost:8080/transfers -H "$J" -H "Idempotency-Key: $1" -d "{\"from\": $2, \"to\": $3, \"amount\": $4}"; }
pay deposit-1 1 2 10000       # [201] external pays alice $100.00
pay pay-1 2 3 2500            # [201] alice pays bob $25.00
pay pay-1 2 3 2500            # [200] the same transfer again, "replayed": true
curl -s localhost:8080/accounts/2/balance; echo     # balance 7500
```

The last three audit events:

```bash
docker compose exec mongo mongosh ledger --quiet --eval 'db.audit.find({}, {_id: 0, _class: 0}).sort({at: -1}).limit(3)'
```

## API

| Endpoint | Body | Success |
|---|---|---|
| `POST /accounts` | `{"name": "alice"}` | 201 `{"id": 2, "name": "alice"}` |
| `GET /accounts/{id}/balance` | | 200 `{"account": 2, "balance": 7500}` |
| `POST /transfers` with an `Idempotency-Key` header | `{"from": 2, "to": 3, "amount": 2500}` | 201 `{"id": 2, "from": 2, "to": 3, "amount": 2500, "replayed": false}` |
| the same request again | | 200, `"replayed": true`, header `Idempotent-Replayed: true` |

Every error has the shape `{"error": "..."}`.

| Status | Message | When |
|---|---|---|
| 400 | `invalid JSON` | the body can't be read, including a fraction such as `25.9` |
| 400 | `id must be a number` | `/accounts/abc/balance` |
| 400 | `name is required` | missing or blank name |
| 400 | `an idempotency key is required` | missing or blank header |
| 400 | `amount must be greater than zero` | zero or negative amount |
| 400 | `from and to must be different accounts` | paying yourself |
| 404 | `account not found` | unknown account id |
| 404 | `not found` | unknown URL |
| 409 | `an account with that name already exists` | name taken |
| 409 | `insufficient funds` | the sender has less than the amount |
| 415 | `unsupported media type` | no `Content-Type: application/json` |
| 422 | `idempotency key was already used for a different request` | same key, other `from`, `to` or `amount` |
| 500 | `internal error` | anything unexpected; the details are only in the server log |

## Design decisions

- **Integer cents, fractions refused.** Amounts are `long`, because `0.1 + 0.2` isn't `0.3` in floating point. By default
  the JSON library would cut `25.9` to `25` and pay it, so `accept-float-as-int=false` turns that into a 400.
- **`schema.sql` with `validate`.** I write the tables myself. Hibernate only checks that the classes match them, and the
  app refuses to start if they don't, so a renamed field can't silently change the database.
- **Lock in id order.** Both accounts are locked with `SELECT … FOR UPDATE`, lowest id first. If A→B and B→A each locked
  its sender first, they could wait for each other forever.
- **Key before balance.** A retry of a payment that already happened must succeed, even if the sender has spent
  everything since. "Insufficient funds" would be wrong.
- **UNIQUE as the last defense.** The locks make retries for the same accounts take turns. The same key sent for *other*
  accounts locks other rows, so only the `UNIQUE` column can stop it, and that request gets a 422.
- **Audit in a filter, after the transaction, fail open.** A filter also sees broken JSON and unknown URLs, which never
  reach the controller. It writes after the transaction has ended, so MongoDB never holds a Postgres lock. If the write
  fails, the reply goes out unchanged, because an error would suggest the payment failed. The driver gives up after
  2 seconds when it can't reach MongoDB, so a request can be that much slower.

## Go and Java side by side

| Topic | Go | Java and Spring Boot | What each hides or shows |
|---|---|---|---|
| Transactions | `Begin`, `defer tx.Rollback`, `Commit` | `@Transactional` on the method; a proxy does the rest | Go shows where the transaction starts and ends. Java hides it, including the cases where there is none. |
| SQL | written by hand, rows copied with `Scan` | entities, method names, JPQL, `@Lock` | Go shows the exact query. Java hides the routine SQL and the row copying. |
| Errors | returned `err` values, mapped to statuses in `errorResponse` | exceptions, mapped in one `@RestControllerAdvice` | Go shows every failure path at the call. Java hides them, and checked and unchecked exceptions roll back differently. |
| Wiring | `NewStore(pool)`, then `newServer(store)` | constructors; Spring creates and connects the beans | Go shows the order of creation. Java hides it: each class only says what it needs. |
| Tests | HTTP tests use a fake ledger; store tests need a running Postgres (skipped on a PC without it) | Testcontainers starts Postgres and MongoDB; MockMvc sends requests | Go shows the seam, an interface you write. Java hides the database setup, and needs Docker. |

**Where Go is better:** you *see* `Begin` and `Commit`. In Java, a call that skips the proxy runs with no transaction,
nothing says so, and money can be lost.

## Why MongoDB for the audit log, and when I'd use Postgres JSONB instead

A transfer request has `from`, `to` and `amount`, a new-account request has `name`, and a broken request has text that
isn't JSON at all. In MongoDB these are three documents with different shapes in one collection, with no schema to write.

Postgres could store the same thing in a `JSONB` column, and that's what I'd choose if the audit log didn't justify running
a second database. It would also let the audit row share a transaction with the payment, which two databases can't do.
Here MongoDB is used partly in order to learn it.

## Known limitations

- **An audit event can be lost** (dual write). Postgres commits and MongoDB is written afterwards; if that write fails,
  the money has moved and the only trace is an `audit event lost` line in the log. The fix is the outbox pattern.
- **Request bodies are stored as they are**, so they must not contain secrets.
- **No authentication.** Anyone who can reach the API can move money.
- **Idempotency keys never expire.**
- **One currency.**
- **No migration tool.** `schema.sql` can create missing tables, but it can't change an existing one.
