# Interview questions: ledger-spring

## Q1. What does @Transactional do, and when does it not work?

Answer: It makes a method run in one database transaction, so everything is saved or nothing is. Spring does it with a
proxy, an object wrapped around my bean, which begins the transaction, calls my method, and commits when it returns. A
RuntimeException rolls it back. It doesn't work when a method calls another method in the same class, because that call
skips the proxy, and it doesn't work on a private method. A checked exception such as IOException commits by default, so
half a payment can be saved. It also doesn't stop two payments from spending the same money; for that I need a lock.

## Q2. How do you stop two payments from spending the same money?

Answer: I lock the sender's account row before I read the balance. In JPA that's a repository method with a pessimistic
write lock, which becomes SELECT FOR UPDATE in Postgres. The second payment waits until the first commits, and then it
sees the new balance. I lock both accounts, always lowest id first, so two opposite transfers can't deadlock. I test it
with twenty payments of 1000 at once from an account holding 5000, and exactly five succeed. A test that sends one
request at a time would pass even without the lock.

## Q3. What is dependency injection, and why use the constructor?

Answer: A class says what it needs, and something else creates those objects and hands them over. In Spring Boot, the
objects Spring creates are called beans: at startup it sees that my controller needs the service and the service needs
the repositories, and builds them in that order. I never write the new calls myself. With the constructor, everything a
class needs is visible in one place, and the fields can be final. The object also can't be created with a dependency left
out by mistake. One bean is shared by all requests, so I never keep one request's data in a field.

## Q4. When would you choose MongoDB over Postgres?

Answer: I'd choose Postgres when there are rules between rows, such as foreign keys, sums and transactions, which is why
the accounts and entries in my ledger are there. I'd choose MongoDB when each record is kept as one whole thing and the
shape differs from one to the next. My audit log is like that: a transfer request, a new-account request and a broken
request all become documents in one collection. To be honest, Postgres could store this too, in a JSONB column. A second
database is one more thing to run, so I'd want a real reason before adding it.

## Q5. Your payment commits but the audit write fails: what happens, and how would you fix it?

Answer: The client still gets 201, because the money really did move and an error would suggest it hadn't. My filter logs
"audit event lost" with the method, path and status, and that event is missing from the audit log. This is the dual-write
problem: two databases can't share one transaction. For a regulator, a hole in an audit log is a real problem. I'd fix it
with the outbox pattern: save the event in Postgres in the same transaction as the money, and copy it to MongoDB later,
retrying until it arrives. Refused requests have no money transaction to join, so they'd need their own insert.
