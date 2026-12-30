# Phase 6 — Payments ledger in Java + Spring Boot (step-by-step guide)

> Read the **Project overview** first, on its own, before you open a terminal. It assumes you have **never seen Spring
> Boot** and that your Java is rusty. The steps start at Step 0.
>
> **Two days.** **Part A** (day 1, Steps 0–2, about 2.5 hours): your first Spring Boot app, then accounts and transfers
> on Postgres. **Part B** (day 2, Steps 3–5, about 2.5 hours): MongoDB and the audit log, a subagent that hunts for
> transaction bugs, then README and interview questions. On day 2, re-read this overview and answer **Check your
> understanding** at the end **before** you start Part B.
>
> Size cap: 6 steps, one function you type by hand (`transfer()`), one big idea (**let the framework do the wiring, and
> know exactly what it does for you**). It runs a little over 700 lines because Spring Boot is explained from zero. `MONGODB.md` is a separate hands-on tutorial; Step 3 uses its first half.

---

## Project overview

### 1. What this project is and why it matters

On Nov 29 you built a payments ledger in Go. Today you build **the same ledger** in Java with Spring Boot. Because you
already know what it must do, all your attention can go to *how Spring Boot does it*.

Banks, insurers, payment companies and most large enterprises run Java services, and Spring Boot is the usual way to
write them. Your November count found 6 job postings you skipped because of it.

**Plain recap of the Go ledger:**
- Money is stored as **integer cents**. $25.00 is `2500`. Never a decimal number, because `0.1 + 0.2` isn't `0.3`.
- **Double-entry:** each transfer writes two entries that add up to zero: `-2500` for alice, `+2500` for bob.
- **A balance isn't stored.** It's the sum of an account's entries.
- **Idempotency key:** the client sends a unique text with each payment. If the network fails and it sends the same
  payment again, the ledger recognizes the key and moves no money the second time.
- **Row locks:** two payments from alice at the same moment must take turns, or she could spend the same money twice.

New today: every request is also written to an **audit log in MongoDB**, a database that stores JSON-like documents.

### 2. Spring Boot from zero

#### 2a. Three names that people mix up

- **Java** is the language. You compile it, and it runs on the **JVM** (Java Virtual Machine).
- **Spring** is a big library (a *framework*) for Java programs. Its main idea: *you* write the classes, *Spring* creates
  the objects and connects them.
- **Spring Boot** is Spring with the setup done. It picks library versions that fit together, starts a web server inside
  your program, and configures things by looking at what you've added.

**Library or framework?** You call a library. A framework calls **you**. In Go, your `main()` started the server and
passed it the store. In Spring Boot, `main()` is one line, and Spring finds your classes and calls your methods.

#### 2b. Beans and dependency injection, on paper

In Go you connected the parts by hand: `store := ledger.NewStore(pool)`, then `newServer(store)`. In Spring you only say
what each class **needs**, in its constructor:

```java
@Service
class LedgerService {
    LedgerService(AccountRepository accounts) { … }      // "I need an AccountRepository"
}

@RestController
class LedgerController {
    LedgerController(LedgerService ledger) { … }          // "I need a LedgerService"
}
```

At startup Spring does this, and you can do it on paper:

```text
 1. scan the package for marked classes     → LedgerController, LedgerService, AccountRepository
 2. who needs whom?                          → Controller → Service → Repository
 3. create them in the right order           → repository first, then service(repository), then controller(service)
```

An object that Spring created and manages is called a **bean**. Handing it over through the constructor is **dependency
injection**. There's one of each bean for the whole program, shared by all requests, so never keep one request's data in a field.

#### 2c. Annotations: labels that Spring reads

`@Something` above a class or method is an **annotation**. By itself it does nothing; it's a label. Spring reads the
labels at startup and acts on them. These are the ones you'll meet:

| # | Annotation | What it tells Spring | In your Go ledger |
|---|---|---|---|
| S1 | `@SpringBootApplication` | start here, scan this package and everything below it | `main.go` |
| S2 | `@RestController` | this class answers HTTP requests, and return values become JSON | `newServer()` |
| S3 | `@GetMapping("/x")`, `@PostMapping("/x")` | this method handles GET /x or POST /x | `mux.HandleFunc("GET /x", …)` |
| S4 | `@PathVariable`, `@RequestBody`, `@RequestHeader` | fill this parameter from the URL, the JSON body, a header | `r.PathValue`, `json.Decode`, `r.Header.Get` |
| S5 | `@Service`, `@Component` | make one bean of this class | `NewStore(pool)` |
| S6 | `@Transactional` | run this method in one database transaction | `Begin`, `Commit`, `defer Rollback` |
| S7 | `@Entity`, `@Id`, `@Column` | this class is a table row, this field is the key, this is the column name | `rows.Scan(&a.ID, …)` |
| S8 | `@RestControllerAdvice`, `@ExceptionHandler` | when any controller throws this exception, reply like this | `writeError()` |
| S9 | `@Document` | this class is a MongoDB document | (new) |

#### 2d. The layers

```text
 HTTP request
     │
     ▼
 AuditFilter            sees every request, writes to MongoDB afterwards     (Step 3)
     │
     ▼
 LedgerController       HTTP only: read the JSON, choose the status code
     │
     ▼
 LedgerService          the rules: locks, keys, balances. @Transactional lives here.   ← you type transfer()
     │
     ▼
 …Repository            the database: one small interface per table
     │
     ▼
 Postgres
```

Each layer talks only to the one below. That's the shape of almost every Spring Boot project you'll ever open.

#### 2e. JPA: tables as classes

In Go you wrote SQL and copied columns into a struct. **JPA** is Java's standard for mapping classes to tables, and
**Hibernate** is the library that does the work. You write a class with `@Entity`, and an **interface** with no code in it:

```java
public interface TransferRepository extends JpaRepository<Transfer, Long> {
    Optional<Transfer> findByIdempotencyKey(String key);
}
```

Nobody writes the class behind it. Spring creates it at startup, and reads the method **name** to build the SQL:
`findBy` + `IdempotencyKey` → `select … from transfers where idempotency_key = ?`. `save`, `findById` and `existsById`
come for free. `Optional` means "maybe a value": it forces you to think about "not found".

#### 2f. `@Transactional`: what it really does (the most important part today)

A **transaction** means all or nothing. On paper, alice pays bob 2500 and the program crashes in the middle:

```text
                        without a transaction          with a transaction
 insert (alice, -2500)  saved                          written, not final yet
 💥 crash
 insert (bob,   +2500)  never happens                  never happens
 result                 $25.00 has vanished            rollback: as if nothing happened
```

`@Transactional` works through a **proxy**: Spring wraps your bean in another object that has the same methods. The
controller gets the wrapper without knowing it:

```text
 controller ──▶ [ proxy:  BEGIN ──▶ your transfer() ──▶ COMMIT ]
                                         │ throws a RuntimeException
                                         └────────────────────────▶ ROLLBACK
```

Three traps come from that picture. Interviewers love them, and your subagent will hunt for them in Step 4:

1. **Calling your own method skips the proxy.** `this.charge()` inside the same class is a direct call. No proxy, no transaction.
2. **Not every exception rolls back.** Java has two kinds. **Unchecked** ones (`RuntimeException`) roll back. **Checked**
   ones (`IOException`, which the compiler makes you declare) **commit** by default. In the paper example: alice's −2500 is saved.
3. **Slow outside calls inside a transaction** (email, HTTP, another database) keep the row locks the whole time, and they
   can't be rolled back.

And one thing it does *not* do: a transaction alone doesn't stop two payments from spending the same money. That takes a **lock**:

```text
 alice has 5000. Two payments of 5000 arrive together.
 no lock:    A reads 5000 ✓   B reads 5000 ✓   A pays   B pays      → alice has −5000
 with lock:  A locks alice    B waits…         A pays, commits   B reads 0 → refused
```

In SQL the lock is `SELECT … FOR UPDATE`. In JPA it's `@Lock(LockModeType.PESSIMISTIC_WRITE)` on the repository method.
We lock accounts **lowest id first**, always. If A→B locked A first and B→A locked B first, each would wait for the other
forever (a **deadlock**).

#### 2g. Document vs. relational: why a second database?

| | Postgres (relational) | MongoDB (document) |
|---|---|---|
| Stores | rows in tables with fixed columns | JSON-like **documents** in **collections** |
| Shape | the same for every row, decided first | each document can differ |
| Good at | rules between rows: foreign keys, sums, transactions | keeping one whole thing together, whatever its shape |
| Here | accounts, transfers, entries | one document per HTTP request |

A transfer request has `from`, `to`, `amount`. A new-account request has `name`. A broken request has garbage. In Postgres
that's three tables or a table full of empty columns. In MongoDB it's three documents in one collection.

**Honest note for interviews:** Postgres could store this too, in a `JSONB` column. A second database is one more thing to run.
We use it to learn it, and because it shows a real problem: **two databases can't share one transaction**. If Postgres commits
and MongoDB is down, the payment exists and its audit document doesn't. You'll see that happen in Step 3.

### 3. Java you need today (compared with Python and Go)

| # | Java | What it means | What you know |
|---|---|---|---|
| J1 | `package com.syriacode.ledger;` | the folder path `com/syriacode/ledger` | Go package |
| J2 | `public class Account { … }` | one public class per file, and the file has its name | Python `class` |
| J3 | `private Long id;` | a field only this class can touch; others call `getId()` | `self._id` |
| J4 | `long` / `Long` | a 64-bit number / the same in a box that can be `null` (no id yet) | Go `int64` / `*int64` |
| J5 | `record TransferRequest(long from, long to, long amount) {}` | a read-only data class in one line. Read with `request.from()` | frozen `@dataclass` |
| J6 | `throw new LedgerException(…)`, `try/catch` | exceptions, like Python. Go returned `err` instead | `raise`, `except` |
| J7 | `List.of(a, b)`, `Optional<Transfer>` | a fixed list; "maybe a Transfer". `<…>` is the type inside | `[a, b]`, `Transfer \| None` |
| J8 | `() -> ledger.transfer(…)` | a lambda: a small function you pass around | `lambda: …` |

**Maven** is Java's build tool. `pom.xml` lists the libraries (like `go.mod`), and `./mvnw` is the **Maven wrapper**: a script in
the repo that downloads the right Maven for you, so you don't install it. `./mvnw test` runs the tests and `./mvnw spring-boot:run`
starts the app. A **starter** is one library that pulls in everything for a job, e.g. `spring-boot-starter-webmvc` for REST APIs.

### 4. How we'll test it

- **Testcontainers:** the tests start a **real, throwaway Postgres and MongoDB in Docker**, and delete them at the end. In Go
  you had to run `docker compose up` first and the tests shared your dev database. Here `./mvnw test` is enough, on your PC and in CI.
- **The ledger rules** with the paper numbers (10,000 in, 2,500 to bob → 7,500 and 2,500).
- **Two race tests**, as in Go: 10 retries at once move money once; 20 payments at once can't overdraw.
- **The API** with **MockMvc**, which sends pretend HTTP requests into the app without a network.
- **Break it on purpose:** remove the lock, and later plant two transaction bugs for the subagent.

### 5. New words (short definitions)

- **REST API:** a service you use over HTTP with URLs and JSON. **Endpoint:** one URL + method, e.g. `POST /transfers`.
- **Tomcat:** the web server inside your app. **Jackson:** the library that turns JSON into objects and back.
- **Repository:** an interface Spring implements, for reading and writing one table or collection.
- **Filter:** code that wraps every HTTP request, before and after the controller.
- **`application.properties`:** the settings file: database address, passwords for local development.
- **JUnit:** Java's test framework (`@Test`). **AssertJ:** readable checks: `assertThat(x).isEqualTo(5)`.
- **Pessimistic lock:** lock first, then work. (*Optimistic*: work, then check at the end whether someone else changed it.)
- **Fail open:** when a helper is broken, carry on without it (our audit log). **Fail closed:** refuse.
- **Outbox pattern:** save the event in the *same* database transaction as the money, and copy it elsewhere later. Next project.

### 6. Today's Claude Code technique: a custom subagent that reviews

A **subagent** is a second Claude with its own empty context, its own instructions and only the tools you allow. In Timelock you made
a Solidity security reviewer. Today's knows only one subject: **Spring transaction bugs**. It's a Markdown file,
`.claude/agents/transaction-reviewer.md`. As always: before you trust it, plant bugs and see whether it finds them.

### 7. Time

| Part | Steps | Real time (about) |
|---|---|---|
| A (day 1) | 0 Java + first app, 1 accounts on Postgres, 2 you type `transfer()` | 2.5 h |
| B (day 2) | 3 MongoDB + audit log, 4 the reviewer subagent, 5 README, INTERVIEW | 2.5 h |

---

## How to use this guide with Claude Code

Every step has **Learn**, **Predict** (write your guess first), **Prompt** (type it into Claude Code in **plan mode**: `Shift+Tab`
until you see `⏸ plan mode on`; read the plan, ask "why?", then approve), **You check**, **Done when** and **Commit**. Inside
Claude Code, `!` runs a command yourself. You'll use two Git Bash windows: **① app** (the running server) and **② work**.

Paths below are short: `…/ledger/` means `src/main/java/com/syriacode/ledger/`, and tests are in `src/test/java/com/syriacode/ledger/`.

---

# Part A (day 1): Spring Boot and the ledger

## Step 0 — Java, the repo, and your first Spring Boot app (about 40 min)

**Learn.** `/new-project` doesn't know Java, so I prepared a starter, `ledger-spring-starter.zip`. It's what
[start.spring.io](https://start.spring.io) makes (that's where Spring projects usually begin), plus a hello endpoint, a test, a CI
workflow and a `CLAUDE.md`. That `CLAUDE.md` matters: Spring Boot 4 renamed many things, and most examples Claude has seen are older.

**Window ②.** Install Java 21, then open a **new** Git Bash window so it's found:

```bash
winget install EclipseAdoptium.Temurin.21.JDK
```

```bash
java -version
docker info --format '{{.ServerVersion}}'
```

**What you should see:** `openjdk version "21…` and a Docker version. (If Docker complains, start Docker Desktop.)

In the folder where you keep your project repos (change the path if the zip is somewhere else):

```bash
gh repo create Syriacode/ledger-spring --public --description "A double-entry payments ledger in Java and Spring Boot, with a MongoDB audit log" --clone
cd ledger-spring
git branch -M main
unzip ~/Downloads/ledger-spring-starter.zip
ls -A
```

**What you should see:** `.claude .git .gitattributes .github .gitignore .mvn CLAUDE.md GUIDE.md INTERVIEW.md MONGODB.md README.md mvnw mvnw.cmd pom.xml src`.

```bash
./mvnw test
```

The first run downloads Maven and the libraries, so give it a few minutes. **What you should see:** `Tests run: 1, Failures: 0, Errors: 0`
and `BUILD SUCCESS`. Now **window ①**, in the same folder:

```bash
./mvnw spring-boot:run
```

**What you should see:** a Spring logo in letters, then `Tomcat started on port 8080` and `Started LedgerApplication in … seconds`. It keeps
running. (If port 8080 is busy, stop your other server.) In **window ②**:

```bash
curl -i http://localhost:8080/hello/alice
```

**What you should see:** `HTTP/1.1 200`, `Content-Type: application/json` and `{"message":"Hello, alice!","length":5}`.

**You check.** Open these three files and find the parts:
- `…/ledger/LedgerApplication.java`: the whole `main`. One annotation (S1), one line.
- `…/ledger/HelloController.java`: `hello()` returns a `Greeting` record (J5). Nobody wrote "convert to JSON" or "status 200". Where did they
  come from? (`@RestController`, S2.) And who calls `new HelloController()`? (Spring: it's a bean, 2b.)
- `pom.xml`: the only version number for Spring is in `<parent>`.

**Predict,** then try: change `"/hello/{name}"` to `"/hi/{name}"` and run the `curl` again *without* restarting. Which one answers? (The old one:
Java is compiled, so restart window ① with Ctrl+C and the same command.) Change it back.

**Done when:** you can say in one sentence what Spring did and what the class did.

**Commit** (the `chmod` line marks `mvnw` as runnable, which Windows doesn't record and CI on Linux needs):

```bash
git add -A
git add --chmod=+x mvnw
git commit -m "Spring Boot starter with a hello endpoint"
git push -u origin main
```

---

## Step 1 — Accounts on Postgres (about 45 min)

**Learn.** Now the lower layers from 2d: an **entity**, a **repository**, a **service**, a **controller**. Two choices to understand:

- **Who creates the tables?** Hibernate can generate them from your classes, but then a renamed field silently changes your database. We write
  `schema.sql` ourselves, as in Go, and set `ddl-auto=validate`: Hibernate only checks that classes and tables match, and refuses to start if not.
- **How do tests find the database?** `TestDatabases.java` declares a Postgres container as a bean, and `@ServiceConnection` tells Spring
  "use this one instead of the address in `application.properties`".

**Predict:** the entity `Account` has no SQL in it. When `save(new Account("alice"))` runs, where does the id come from?

**Prompt (plan mode):**
> Read @CLAUDE.md and @GUIDE.md sections 2 and 3. Add accounts on Postgres. pom.xml: spring-boot-starter-data-jpa, postgresql (runtime), and
> for tests spring-boot-testcontainers and testcontainers-postgresql. docker-compose.yml: postgres:17 on 127.0.0.1:5435, user, password and
> database "ledger", a named volume, a healthcheck, mem_limit 256m. src/main/resources/schema.sql, safe to run again: accounts (id bigserial, name
> unique, allow_negative default false), transfers (id, idempotency_key unique, from_account, to_account, amount > 0, created_at default now()),
> entries (id, transfer_id, account_id, amount <> 0) with foreign keys and an index on entries.account_id, and an "external" account with
> allow_negative true. application.properties: that database, spring.sql.init.mode=always, ddl-auto=validate, open-in-view=false. Classes: Account
> and Entry entities; AccountRepository; EntryRepository with balanceOf(long accountId) as a JPQL sum, 0 if there are no entries; LedgerException (a
> RuntimeException with an HttpStatus); LedgerService with createAccount(name) (400 empty name, 409 name taken) and balance(accountId) (404
> unknown); LedgerController with POST /accounts (201, id and name) and GET /accounts/{id}/balance (account, balance); ErrorHandler as a
> @RestControllerAdvice: every error is {"error": "..."}, invalid JSON and a non-number id are 400, unexpected ones are logged and answered with
> "internal error". Tests: TestDatabases, a @TestConfiguration with a PostgreSQLContainer bean (postgres:17, method name postgresContainer) and @ServiceConnection, and LedgerApiTest with MockMvc. Delete the hello classes.

**You check:**
- `…/ledger/Account.java`: find `@Entity`, `@Id` and the **empty constructor**. JPA needs it: it makes an empty object first and fills it from the row.
- `…/ledger/EntryRepository.java`: the `@Query` says `from Entry e`, not `from entries`. **JPQL** is SQL over *classes*, not tables.
- `…/ledger/LedgerService.java`, `createAccount()`: "name taken" comes from **catching** the database's UNIQUE error, not from looking first. Why? (Two requests
  could both look, both see "free", and both insert.)
- The prediction: Postgres makes the id (`BIGSERIAL`), and Hibernate puts it into your object after the insert. Before `save` it's `null`: that's why `Long` (J4).

**Run it.** Window ②, then restart the app in window ①:

```bash
docker compose up -d --wait
```

```bash
./mvnw spring-boot:run
```

Window ②. JSON requests need the `Content-Type` header; your Go server didn't care, Spring does:

```bash
J="Content-Type: application/json"
curl -s -X POST localhost:8080/accounts -H "$J" -d '{"name": "alice"}'; echo
curl -s -X POST localhost:8080/accounts -H "$J" -d '{"name": "bob"}'; echo
curl -s -X POST localhost:8080/accounts -H "$J" -d '{"name": "bob"}'; echo
curl -s localhost:8080/accounts/2/balance; echo
curl -s -X POST localhost:8080/accounts -d '{"name": "carol"}'; echo
```

**What you should see:**

```text
{"id":2,"name":"alice"}
{"id":3,"name":"bob"}
{"error":"an account with that name already exists"}
{"account":2,"balance":0}
{"error":"unsupported media type"}          ← no Content-Type header
```

(Id 1 is `external`. If your ids differ, use yours below. A failed insert also uses up a number, so gaps are normal.)

Now the tests: `./mvnw test`. **What you should see:** log lines about `postgres:17` starting, then `BUILD SUCCESS`. Run `docker ps` during the test and you'll see
an extra Postgres that disappears afterwards.

**Done when:** the five `curl` lines behave as above, and the tests are green.

**Commit:** `Accounts and balances on Postgres with JPA`, then `git push`.

---

## Step 2 — You type `transfer()` (about 65 min)

**Learn.** Re-read **2f** now. This is the function your Go `Store.Transfer` was, about 110 lines there. Watch what disappears (`Begin`, `Rollback`,
`Commit`, `Scan`, `if err != nil`) and what stays: the **order** of the four steps.

```text
 1. lock both accounts        so nobody else can spend this money now
 2. have we seen this key?    before the balance check! a retry must succeed even if alice has spent everything since
 3. enough money?
 4. write transfer + 2 entries
```

**Prompt (plan mode):**
> Prepare transfers, but leave LedgerService.transfer() to me. Add record TransferRequest(long from, long to, long amount); entity Transfer
> (constructor from key and request, getters, matches(request) comparing from, to and amount); record TransferResult(id, from, to, amount, replayed) with
> a static of(transfer, replayed); TransferRepository with findByIdempotencyKey returning an Optional; AccountRepository.lockAll(Collection<Long> ids) with
> PESSIMISTIC_WRITE and "order by a.id". In LedgerService add the repository, and private helpers: validate(key, request) with 400 for a missing or
> blank key ("an idempotency key is required"), amount not above zero ("amount must be greater than zero") and same account ("from and to must be
> different accounts"); keyReused() returning a LedgerException 422 "idempotency key was already used for a different request"; saveTransfer(key,
> request) that uses saveAndFlush and turns DataIntegrityViolationException into keyReused(). Add transfer(key, request) that only throws
> UnsupportedOperationException. LedgerController: POST /transfers with an optional Idempotency-Key header: 201, or 200 with "Idempotent-Replayed: true"
> when replayed. Set spring.jackson.deserialization.accept-float-as-int=false. Then LedgerServiceTest against the real Postgres: 10000 in and 2500 to bob
> gives 7500 and 2500; overdraft refused and nothing written; bad requests refused; same key twice moves money once, even when alice has 0
> left; same key with another amount refused; every transfer's entries add up to zero; 10 threads with the same key at the same moment move money
> once; 20 threads paying 1000 from an account with 5000: exactly 5 succeed. In LedgerApiTest: 201 then 200, 409, 422, and amount 25.9 gives 400.

Approve, let it finish, and see the tests **fail** with `UnsupportedOperationException`. Good: now they're your specification.

**Type this yourself** in `…/ledger/LedgerService.java`, replacing the empty `transfer()`. Say each comment out loud before you type its block:

```java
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
```

`a ? b : c` is Python's `b if a else c`. The accounts come back sorted by id, so the sender can be first or second. The annotation must be Spring's:
`import org.springframework.transaction.annotation.Transactional;`

```bash
./mvnw test
```

**Done typing when:** `BUILD SUCCESS`. **You check** that you can answer: where is the `COMMIT`? (Nowhere in your code: the proxy does it after `return`.) And when
`insufficient funds` is thrown, who releases the locks? (The proxy's `ROLLBACK`. `LedgerException` is a `RuntimeException`, trap 2.)

**A trap worth seeing:** the `accept-float-as-int=false` line. Without it, `{"amount": 25.9}` is silently cut to `25` and the payment goes through. Find the
test for it in `LedgerApiTest.java`.

**Break it on purpose.** Commit first (`git add -A && git commit -m "Transfers with locks and idempotency keys"`). **Predict** which tests fail, then delete the line starting with
`@Lock(` in `…/ledger/AccountRepository.java`, and run:

```bash
./mvnw test -Dtest=LedgerServiceTest
git checkout src/main
```

**What you should see:** exactly the **two race tests** fail; the other six pass. Six green tests, and alice can spend money she doesn't have: that's why race tests exist.

**Try it for real** (restart window ① first):

```bash
pay() { curl -s -w '  [%{http_code}]\n' -X POST localhost:8080/transfers -H "$J" -H "Idempotency-Key: $1" -d "{\"from\": $2, \"to\": $3, \"amount\": $4}"; }
pay deposit-1 1 2 10000
pay pay-1 2 3 2500
pay pay-1 2 3 2500
pay pay-1 2 3 9000
pay too-much 3 2 999999
curl -s localhost:8080/accounts/2/balance; echo
```

**What you should see:** `[201]`, `[201]`, then the same transfer with `"replayed":true` and `[200]`, then `[422]`, `[409]`, and a balance of `7500`.
(In a new window, set `J` again.)

> **Stop here. Part A is done when** the tests are green, you've seen the two race tests fail without the lock, the last balance is 7500, and
> CI is green on GitHub after `git push`.

---

# Part B (day 2): MongoDB, the audit log and the reviewer

## Step 3 — MongoDB, then an audit log of every request (about 70 min)

**Learn, part 1: hands on first.** Start MongoDB, then do **parts 1–4 of `MONGODB.md`** (about 30 minutes): documents, find, update, and grouping. Parts 5–7
are for another day.

**Prompt:**
> Add MongoDB to @docker-compose.yml: image mongo:8, service name mongo, 127.0.0.1:27018 to 27017, a named volume, command --wiredTigerCacheSizeGB 0.25,
> mem_limit 768m, healthcheck with mongosh ping. Don't change the Postgres service.

```bash
docker compose up -d --wait
docker compose exec mongo mongosh ledger
```

If Git Bash says `the input device is not a TTY`, put `winpty` in front of the command. Now go to `MONGODB.md`, and come back after part 4.

**Learn, part 2: where does the audit code go?** Not in the controller: it wouldn't see broken JSON or unknown URLs. A **filter** wraps everything (2d):

```java
        var copy = new ContentCachingRequestWrapper(request, MAX_BODY_BYTES);   // a body can be read only once, so keep a copy
        Instant start = Instant.now();
        try {
            chain.doFilter(copy, response);                  // the controller and everything else happens in here
        } finally {
            record(copy, response.getStatus(), start);       // always, also after errors
        }
```

`record()` runs **after** the transaction, so a slow MongoDB never holds your Postgres locks (trap 3).

**Predict:** MongoDB is down and alice pays bob. Should the client get an error? What does an error make the client believe?

**Prompt (plan mode):**
> Read @CLAUDE.md and @GUIDE.md sections 2d, 2g and Step 3. Add an audit log in MongoDB. pom.xml: spring-boot-starter-data-mongodb, and for tests
> testcontainers-mongodb. application.properties: spring.mongodb.uri for 127.0.0.1:27018, database ledger, with serverSelectionTimeoutMS=2000. Classes:
> AuditEvent, a record with @Document("audit"): id, at, method, path, status, millis, idempotencyKey and request (Map<String, Object>, the JSON body as a nested
> document); AuditRepository, a MongoRepository with findByIdempotencyKeyOrderByAt; AuditFilter, a OncePerRequestFilter as in Step 3, keeping at most
> 10000 bytes of the body, storing a body that isn't a JSON object as {"unreadable": text}, and null when there is none. If saving fails, log an error
> "audit event lost: method path status" and let the reply go out unchanged. Tests: add a MongoDBContainer bean (mongo:8, method name mongoContainer) to TestDatabases; in LedgerApiTest, the same
> key with 2500, 2500 and 9000 leaves three audit events with status 201, 200, 422, and the third one's request amount is 9000.

**You check:**
- `…/ledger/AuditEvent.java`: no `schema.sql` for it, and no `CREATE`. The collection appears with the first document.
- `…/ledger/AuditFilter.java`: the `catch` around `save`. This is **fail open**: the payment matters more than its log line.
- `TestDatabases.java`: the method is called `mongoContainer()`, not `mongo()`. A bean's name is its method's name, and Spring Boot already has a bean
  called `mongo`. Two beans with one name, and the app won't start (`BeanDefinitionOverrideException`).
- `./mvnw test`: two containers now, all green.

**Look at it.** Restart window ①. In window ② use new keys (and set `J` and `pay` again if it's a new window):

```bash
pay lunch-1 2 3 700
pay lunch-1 2 3 700
curl -s -X POST localhost:8080/transfers -H "$J" -d '{not json'; echo
docker compose exec mongo mongosh ledger --quiet --eval 'db.audit.find({}, {_id: 0, _class: 0}).sort({at: -1}).limit(3)'
```

**What you should see:** three documents, newest first. The broken one has `status: 400` and `request: { unreadable: '{not json' }`; the others have
`idempotencyKey: 'lunch-1'`, status `200` and `201`, and `request: { from: 2, to: 3, amount: 700 }`. Different shapes, one collection.

A question your ledger tables can't answer, because refused payments leave no row there: **how many requests ended in each status?**

```bash
docker compose exec mongo mongosh ledger --quiet --eval 'db.audit.aggregate([{$group: {_id: "$status", n: {$sum: 1}}}, {$sort: {_id: 1}}])'
```

**Now break MongoDB:**

```bash
docker compose stop mongo
pay dinner-1 2 3 100
time pay dinner-2 2 3 100
docker compose start mongo
docker compose exec mongo mongosh ledger --quiet --eval 'db.audit.countDocuments({idempotencyKey: /^dinner/})'
```

**What you should see:** `[201]` twice, the second one after about **2 seconds** (the first may fail fast, because its open connection
was just closed; then the driver waits for our 2-second limit); `audit event lost: POST /transfers 201` twice in window ①; and a count of `0`. The money moved and
the audit log doesn't know. An error would have been worse: the client would think the payment failed. But for a regulator, a hole in an audit log is a real problem.
That's the **dual-write problem**, and the fix (the outbox pattern) is the next project's subject. Write it in "Known limitations".

**Done when:** tests green, and you saw the lost event yourself.

**Commit:** `Audit every request to MongoDB`, then `git push`.

---

## Step 4 — A subagent that hunts transaction bugs (about 40 min)

**Learn.** You'll write a reviewer that knows only the traps from 2f, with **read-only tools**, so it can report but not "fix". Then you plant two bugs
on a branch and see whether it finds them **blind**.

**Prompt:**
> Create a project subagent in .claude/agents/transaction-reviewer.md with name transaction-reviewer, tools Read, Grep and Glob only, and a description saying it
> reviews Spring code for database transaction bugs after changes to services or repositories. Its instructions: check only these: (1) a method that writes more than once
> without @Transactional; (2) @Transactional skipped by a call from the same class, or on a private method; (3) a checked exception that can leave a
> @Transactional method, which commits by default; (4) an exception caught inside the transaction and ignored; (5) HTTP, files or another database inside a transaction;
> (6) a balance read without a lock, or locks taken in a different order. For each finding give file and line, the trap number, a concrete example with amounts of what goes wrong, and
> the smallest fix. If a check finds nothing, say so. Never guess; if unsure, say what to look at.

**You check** the file: `tools: Read, Grep, Glob` is at the top between the `---` lines. Commit it: `Add a transaction-reviewer subagent`. Then `/exit`,
and start `claude` again so the new agent is loaded.

**Review the good code first:**
> Use the transaction-reviewer subagent on src/main/java.

It should find nothing serious in `transfer()`. If it reports something, decide yourself: real, known, or wrong.

**Plant the bugs.** On a branch, create `…/ledger/FeeService.java` by copying this. It looks reasonable. **Predict:** find both bugs before the agent does.

```bash
git switch -c planted-bugs
```

```java
package com.syriacode.ledger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Charges accounts a monthly fee and writes a receipt line for each one. */
@Service
public class FeeService {

    private final TransferRepository transfers;
    private final EntryRepository entries;
    private final Path receipts = Path.of("receipts", "fees.txt");

    public FeeService(TransferRepository transfers, EntryRepository entries) {
        this.transfers = transfers;
        this.entries = entries;
    }

    public void chargeAll(List<Long> accountIds, long feeAccount, long cents) throws IOException {
        for (long accountId : accountIds) {
            charge(accountId, feeAccount, cents);
        }
    }

    @Transactional
    public void charge(long accountId, long feeAccount, long cents) throws IOException {
        var request = new TransferRequest(accountId, feeAccount, cents);
        Transfer fee = transfers.save(new Transfer("fee-" + UUID.randomUUID(), request));
        entries.save(new Entry(fee.getId(), accountId, -cents));
        Files.writeString(receipts, accountId + " paid " + cents + "\n", StandardOpenOption.APPEND);
        entries.save(new Entry(fee.getId(), feeAccount, cents));
    }
}
```

`./mvnw test` is **green**: no test uses this class. Then, without hints:

> Use the transaction-reviewer subagent on @src/main/java/com/syriacode/ledger/FeeService.java.

**The answers** (score the agent against them):
1. `chargeAll` calls `charge` in its **own class**, so there's no proxy and no transaction (trap 1).
2. `Files.writeString` can throw `IOException`, a **checked** exception, so the transaction **commits** halfway (trap 2). The `receipts` folder doesn't exist, so
   this happens every time: I ran it with a fee of 500, and the account had −500 while the fee account had 0. Five dollars gone, and all tests green.

Extra credit if it also reports the file write inside the transaction, and the balance that's never checked or locked.

**Clean up:**

```bash
rm src/main/java/com/syriacode/ledger/FeeService.java
git switch main
git branch -D planted-bugs
```

**Done when:** you know what your reviewer catches and misses, and `git status` is clean on `main`.

*Optional: skip if you're over time.* Before deleting, fix both bugs: `@Transactional(rollbackFor = Exception.class)`, and move `chargeAll` into another class.

---

## Step 5 — README, INTERVIEW and the last push (about 40 min)

**Learn.** The interesting part of this README is the comparison: same ledger, two languages. Keep the Go repo open: `../payments-ledger/ledger/store.go`.

```text
/clear
```

**Prompt (plan mode):**
> Read @GUIDE.md (Project overview only), all .java files, and ../payments-ledger/ledger/store.go and server.go. Fill in README.md: keep the title; "What it does" in 4
> lines; the layer diagram from 2d; run commands and curl examples; the API and error table; "Design decisions" (integer cents and refusing fractions; schema.sql with
> validate; lock in id order; key before balance; UNIQUE as the last defense; audit in a filter, after the transaction, fail open with a 2-second timeout); "Go and
> Java side by side", a table: transactions, SQL, errors, wiring, tests, and what each hides or shows; "Why MongoDB for the audit log, and when I'd use Postgres JSONB
> instead"; "Known limitations" (an audit event can be lost: dual write; request bodies are stored as they are, so no secrets in them; no authentication; keys never expire; one currency; no migration tool).
> Then replace INTERVIEW.md with 5 questions and model answers, spoken style, 4-8 sentences: 1. What does @Transactional do, and when does it not work? 2. How do you stop two payments from
> spending the same money? 3. What is dependency injection, and why use the constructor? 4. When would you choose MongoDB over Postgres? 5. Your payment commits but the audit write
> fails: what happens, and how would you fix it? Use only facts from the code and the overview. Run ./mvnw test once at the end.

**You check:**
- In the Go/Java table, find one row where **Go** is better. (Good answer: in Go you *see* `Begin` and `Commit`; in Java a forgotten proxy rule loses money silently.)
- Say answer 1 out loud without looking. It's the most common Spring interview question.
- Run each command in the README once.

**Done when:** everything is pushed and CI is green:

```bash
git push
gh run watch $(gh run list --branch main --limit 1 --json databaseId --jq '.[0].databaseId') --exit-status
docker compose stop
```

**Commit:** `Add README and INTERVIEW` (before the push).

---

## Check your understanding (answer these on day 2, before Part B)

1. Who creates the `LedgerService` object, and how does the controller get it?
   <details><summary>Answer</summary>Spring, at startup, because of <code>@Service</code>. It passes it to the controller's constructor. That's dependency injection, and the object is a bean.</details>

2. `transfer()` throws "insufficient funds" after locking two rows. What happens to the locks?
   <details><summary>Answer</summary>The exception is a RuntimeException, so the proxy rolls back, and the end of a transaction releases its row locks.</details>

3. alice has 0 left. Her app retries yesterday's payment of 2500 with the same key. Which answer, and why?
   <details><summary>Answer</summary>200 with <code>replayed: true</code>. The key is checked before the balance. The payment already happened, so "insufficient funds" would be a lie.</details>

4. `a()` calls `b()` in the same class, and only `b()` has `@Transactional`. Someone calls `a()` from outside. Is there a transaction?
   <details><summary>Answer</summary>No. The outside call goes through the proxy to <code>a()</code>, which has no annotation, and the inner call goes directly to <code>b()</code>.</details>

5. You remove `@Lock`, and 6 of 8 tests stay green. What does that tell you?
   <details><summary>Answer</summary>Tests that run one request at a time can't see race conditions. Only tests with many threads at once protect the lock.</details>

6. What does `ddl-auto=validate` do if you rename the field `amount` in `Entry.java` to `cents`?
   <details><summary>Answer</summary>The app refuses to start, because the table has no column <code>cents</code>. That's better than failing at the first payment. (Or keep the column with <code>@Column(name = "amount")</code>.)</details>

---

## Level up

**32. Give a reviewer subagent one subject and read-only tools, then test it on bugs that your tests can't see.** Write the known traps of your framework into
`.claude/agents/<name>.md` as a numbered checklist, and ask for file, line and a concrete example with numbers, so a vague finding stands out. Run it on good code first (does it
cry wolf?), then on a planted bug, without hints. And when a library is newer than most examples, put the new names in `CLAUDE.md`, or Claude will write last year's version. (Phase 6)

**Where to read more:** [Spring Boot tutorial](https://docs.spring.io/spring-boot/4.2/tutorial/index.html) ·
[Accessing Data with MongoDB](https://spring.io/guides/gs/accessing-data-mongodb) · [Claude Code subagents](https://code.claude.com/docs/en/sub-agents)

When you've pushed, tell your roadmap chat **"done"** with the repo link.
