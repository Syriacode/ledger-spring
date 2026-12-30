# MongoDB, hands on

> A tutorial you type along with, using payments as the example. **Parts 1–4** (about 30 minutes) are what Step 3 of `GUIDE.md` needs.
> **Parts 5–7** (about 40 minutes) are for another day: indexes, modelling, and where to learn more. **Predict** each result before you press Enter.

**Start:** in the `ledger-spring` folder, with Docker running:

```bash
docker compose up -d --wait
docker compose exec mongo mongosh playground
```

(`the input device is not a TTY`? Put `winpty` in front.) `mongosh` is MongoDB's shell, and it speaks JavaScript. The prompt says `playground>`: that's the
database you're in, separate from your ledger's. Nobody created it. It appears when you store something. Leave with `exit`.

## Part 1 — The words, and your first document

| Postgres | MongoDB | |
|---|---|---|
| database | database | |
| table | **collection** | has no fixed columns |
| row | **document** | a JSON-like object, up to 16 MB |
| column | **field** | can hold a number, a text, a list, or another document |
| primary key | **`_id`** | made for you if you don't give one |
| `JOIN` | usually none: keep together what you read together | `$lookup` exists |

MongoDB stores documents as **BSON**, a binary form of JSON with more types: dates, 64-bit integers, exact decimals.

```js
db.payments.insertOne({ from: "alice", to: "bob", amount: 2500, status: "completed", tags: ["rent"] })
```

**What you should see:** `acknowledged: true` and an `insertedId: ObjectId('…')`. Now five more. Look at them first: three have fields that the others don't.

```js
db.payments.insertMany([
  { from: "alice", to: "carol", amount: 1200, status: "completed", tags: ["food"] },
  { from: "bob",   to: "carol", amount: 800,  status: "failed", error: { code: 409, message: "insufficient funds" } },
  { from: "carol", to: "alice", amount: 5000, status: "completed", tags: ["rent", "late"] },
  { from: "bob",   to: "alice", amount: 300,  status: "completed", card: { brand: "visa", last4: "4417" } },
  { from: "alice", to: "bob",   amount: 700,  status: "failed", error: { code: 422, message: "key reused" } }
])
db.payments.countDocuments()
```

**What you should see:** `6`. In Postgres, `error` and `card` would need new columns or tables. Here they just exist where they're needed.

## Part 2 — Finding documents

You describe what you want with a document. An empty one, `{}`, matches everything.

```js
db.payments.find()                                              // SELECT *
db.payments.find({ from: "alice" }, { _id: 0, to: 1, amount: 1 })   // WHERE from='alice', only two fields
```

The second `{ }` is the **projection**: `1` = show it, `0` = hide it. **You should see** bob 2500, carol 1200, bob 700.

Comparisons use operators that start with `$`:

| You want | You write | Result here |
|---|---|---|
| amount ≥ 1000 **and** completed | `{ amount: { $gte: 1000 }, status: "completed" }` | 3 documents |
| a field **inside** a document | `{ "error.code": 409 }` (the quotes are required) | bob → carol |
| a list that **contains** a value | `{ tags: "rent" }` | 2 |
| the field exists | `{ card: { $exists: true } }` | 1 |
| either … or | `{ $or: [{ from: "carol" }, { to: "carol" }] }` | 3 |

Try each one inside `db.payments.countDocuments( … )`. Sort and limit are added at the end; `-1` is descending:

```js
db.payments.find({ status: "completed" }, { _id: 0, from: 1, amount: 1 }).sort({ amount: -1 }).limit(2)
```

**You should see** carol 5000 and alice 2500.

**The classic trap. Predict:** `db.payments.countDocuments({ amount: "2500" })`. The answer is `0`, and no error. `"2500"` is text and `2500` is a number, and nobody checks for you.
A misspelled field name (`{ form: "alice" }`) also gives 0 without a complaint. The freedom has a price.

## Part 3 — Changing documents

```js
db.payments.updateOne({ from: "bob", status: "failed" }, { $set: { status: "retried" }, $inc: { attempts: 1 } })
db.payments.find({ status: "retried" }, { _id: 0 })
```

**You should see** `matchedCount: 1, modifiedCount: 1`, and then the document with `attempts: 1`. That field didn't exist; `$inc` started it at 0 and added 1.

- `$set` changes only the fields you name. `$inc` adds to a number. `$push` adds to a list. `$unset` removes a field.
- One update of **one** document is always all-or-nothing, without a transaction.

```js
db.payments.updateMany({ from: "alice" }, { $push: { tags: "reviewed" } })
db.payments.updateOne({ from: "dave" }, { $set: { status: "x" } })
db.payments.deleteOne({ status: "retried" })
```

**You should see** 3 modified, then `matchedCount: 0` (nothing found is not an error, so real code must check that number), then `deletedCount: 1`. Five documents are left.

## Part 4 — Grouping: the aggregation pipeline

Documents flow through **stages**, like a Unix pipe. Each stage's output is the next one's input:

```js
db.payments.aggregate([
  { $match: { status: "completed" } },                                           // WHERE
  { $group: { _id: "$from", total: { $sum: "$amount" }, payments: { $sum: 1 } } },   // GROUP BY from
  { $sort: { total: -1 } }                                                       // ORDER BY
])
```

**On paper first.** Completed payments by sender: alice 2500 + 1200, carol 5000, bob 300. **What you should see:**

```text
{ _id: 'carol', total: 5000, payments: 1 }
{ _id: 'alice', total: 3700, payments: 2 }
{ _id: 'bob',   total: 300,  payments: 1 }
```

In `$group`, `_id` means "group by this". `"$from"` with a dollar sign means "the value of the field from"; without it, it's just the text "from".
`$sum: 1` counts. `$match` goes first, so later stages have less to do.

**Exercises** (write your answer, then open):

1. Who sent money to alice, and how much?
   <details><summary>Answer</summary><code>db.payments.find({ to: "alice" }, { _id: 0, from: 1, amount: 1 })</code>: carol 5000, bob 300.</details>
2. How many payments are there per status?
   <details><summary>Answer</summary><code>db.payments.aggregate([{ $group: { _id: "$status", n: { $sum: 1 } } }])</code>: completed 4, failed 1.</details>
3. The average completed amount? (`$avg`; use `_id: null` for "all in one group")
   <details><summary>Answer</summary><code>db.payments.aggregate([{ $match: { status: "completed" } }, { $group: { _id: null, avg: { $avg: "$amount" } } }])</code>: 2250.</details>
4. How often is each tag used? (`{ $unwind: "$tags" }` turns one document with 2 tags into 2 documents with 1)
   <details><summary>Answer</summary><code>db.payments.aggregate([{ $unwind: "$tags" }, { $group: { _id: "$tags", n: { $sum: 1 } } }, { $sort: { n: -1, _id: 1 } }])</code>: reviewed 3, rent 2, food 1, late 1.</details>

**That's enough for today's project.** Type `exit` and go back to Step 3 of `GUIDE.md`.

---

## Part 5 — Indexes (another day)

Without an index, MongoDB reads every document (`COLLSCAN`, a collection scan). See it with 100,000 documents:

```js
const docs = []
for (let i = 0; i < 100000; i++) docs.push({ user: "user" + (i % 1000), amount: i })
db.big.insertMany(docs)
db.big.find({ user: "user7" }).explain("executionStats").executionStats.totalDocsExamined
```

**Predict,** then create the index and ask again:

```js
db.big.createIndex({ user: 1 })
db.big.find({ user: "user7" }).explain("executionStats").executionStats.totalDocsExamined
```

**What you should see:** `100000`, then `100`: exactly the documents it returns. It's the same idea as `entries_account_id_idx` in your `schema.sql`, with the same price: each write must
update the index too. Three kinds to know:

- **Compound:** `{ user: 1, amount: -1 }` serves "this user's payments, biggest first". It also serves queries on `user` alone, but not on `amount` alone.
- **Unique:** `db.keys.createIndex({ key: 1 }, { unique: true })`. This is how you'd protect idempotency keys here.
- **TTL (time to live):** `db.audit.createIndex({ at: 1 }, { expireAfterSeconds: 7776000 })` deletes documents about 90 days after their `at` date. Useful for logs. **Don't run it on an audit
  log you're legally required to keep.**

## Part 6 — Modelling: embed or reference?

The main design question in MongoDB: put related data **inside** the document, or in its own collection with an id?

```js
// embedded: one read gets everything
{ _id: 1, customer: "alice", lines: [ { item: "book", cents: 1500 }, { item: "pen", cents: 200 } ] }
// referenced: like a foreign key, but nothing checks it
{ _id: 1, customerId: 77 }
```

| Embed when | Reference when |
|---|---|
| you always read them together (an invoice and its lines) | you read them separately (a customer and 10 years of payments) |
| the list stays small | the list grows without end (16 MB limit!) |
| the inner part belongs to one parent | many parents share it, and it changes |

Start from the **questions your app asks**, not from the shape of the data. That's the opposite of what we teach in a relational database course.

**Why the ledger itself stays in Postgres.** A transfer touches several rows with rules *between* them: entries add up to zero, accounts exist, keys are unique. Postgres enforces most of that
by itself. MongoDB does have multi-document transactions, but only on a **replica set** (several copies), not on the single server we run, and it has no foreign keys.

**Exercise:** an app stores conversations with messages (your CourseMate, say). Embed the messages, or reference them?
<details><summary>Answer</summary>A chat can grow without limit, so usually: one document per message with a <code>conversationId</code> and an index on it. For short chats that are always loaded whole, embedding is simpler. Say
which question the app asks most, and you've answered it well.</details>

**Clean up:** `db.dropDatabase()`. Check that the prompt says `playground` first!

## Part 7 — Where to go next (all free)

- [Introduction to MongoDB](https://learn.mongodb.com/learning-paths/introduction-to-mongodb): MongoDB University's own beginner course. Start here. It uses their cloud service (Atlas); if it ever asks for a
  card, skip that part, because everything also works in your local container.
- [Using MongoDB with Java](https://learn.mongodb.com/learning-paths/using-mongodb-with-java): the plain Java driver, which Spring Data uses underneath.
- [MongoDB Java Developer Path](https://learn.mongodb.com/learning-paths/mongodb-java-developer-path): the longer path towards their certification.
- [Accessing Data with MongoDB](https://spring.io/guides/gs/accessing-data-mongodb): Spring's short guide. You'll recognize every line after Step 3.
