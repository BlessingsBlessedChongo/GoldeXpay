# How GoldeXpay works

A tour of the code in the order a payment travels through it, followed by the
questions an interviewer is likely to ask about a project like this.

## 1. Money is whole numbers

Every amount is a `long` holding ngwee: `150000` means K1,500.00. Decimals
such as `double` cannot represent 0.1 exactly, so sums of them drift by tiny
amounts, and in a ledger a tiny drift is a failed audit. Whole numbers do not
drift. The database column is `bigint` with `CHECK (amount > 0)`.

## 2. The ledger (`ledger` package)

Three tables, defined in `V1__ledger.sql`:

- **`account`**: a named pot, with a type (asset, liability, equity, revenue,
  expense).
- **`journal_entry`**: one thing that happened, with a unique `reference`.
- **`posting`**: one side of an entry: debit or credit this account by this
  amount.

`LedgerService.post` is the only way in. It checks that the entry has at least
two lines, every amount is positive, every account exists, all accounts share
a currency, and total debits equal total credits. Then it saves the entry and
its postings together.

Three rules are also enforced by PostgreSQL itself:

- A **deferred constraint trigger** adds up each entry's postings when the
  transaction commits and refuses the commit if they do not balance.
- **Triggers** refuse any `UPDATE` or `DELETE` on entries and postings. A
  mistake is corrected with a new entry that reverses the old one, as in real
  bookkeeping.
- A **unique constraint** on `reference` means the same event cannot be
  recorded twice.

An account's balance is not stored. It is worked out from its postings
(`PostingRepository.totalFor`), so it can never disagree with them.

`post` joins the caller's transaction. `postOnce` is for callers without one:
it runs `post` in its own transaction and, if two identical requests race and
the unique constraint rejects one, returns the entry that got in first.

## 3. Starting a payment (`PaymentService.create`)

1. Validate the request and normalise the phone number to `260XXXXXXXXX`.
2. In one short transaction, look for a payment with this idempotency key. If
   there is one with the same details, return it. If the details differ,
   refuse with 409. Otherwise save a new payment as `CREATED`.
3. **After** that transaction has committed, call the network
   (`send`). This order matters twice over: a slow network never holds a
   database lock, and if the service crashes mid-call the payment is already
   on record for the background check to pick up.
4. Record what the network said:
   - accepted: the payment becomes `PENDING`;
   - refused (it answered "no"): `FAILED`, and the customer was never asked;
   - no answer at all: it stays `CREATED`. We do not know whether the request
     arrived, so we do not guess.

## 4. The network (`provider` and `simulator` packages)

`MobileMoneyProvider` is the only thing the payment code knows about a
network: request a collection, look one up, list them all.
`HttpMobileMoneyProvider` implements it over real HTTP with timeouts.

The other end is `Simulator`, which keeps its own records in a table the payment
code never reads (so a restart does not make it forget who paid) and has a
**mode** that decides how it treats new requests: approve, decline, send the
confirmation twice, stay silent, wait for a button, or be down. Confirmations
are sent back over HTTP to `/api/webhooks/mobile-money`, signed.

## 5. Confirmations (`PaymentController.confirmation`, `PaymentService.apply`)

1. **Check the signature.** `Signatures` computes HMAC-SHA256 over the event
   id, payment id, status and amount with a shared secret, and compares in
   constant time. A wrong or missing signature gets 401.
2. **Lock the payment row** (`SELECT ... FOR UPDATE`). Two confirmations for
   the same payment now queue up instead of running side by side.
3. **Have we seen this event id?** If so, note the repeat and stop.
4. **Apply it according to the payment's status:**
   - open or expired, and the network says paid: write the ledger entry and
     mark the payment `SUCCEEDED`, in the same transaction;
   - open or expired, and the network says failed: mark it `FAILED`;
   - already in that final state: ignore;
   - contradicts the record (failed after succeeded, or the wrong amount):
     change nothing and flag it for a person.
5. Save the event, so the next repeat is recognised.

There are three independent defences against double-recording: the event id,
the payment's status, and the ledger's unique reference `payment:<id>`.

## 6. The safety net (`PendingPaymentChecker`, `PaymentService.checkOpen`)

Every few seconds, payments that have been quiet for too long are looked up
at the network:

- the network has an answer: apply it, using the same event id the network's
  own confirmation would carry, so a late webhook is treated as a repeat;
- still waiting and past its deadline: `EXPIRED`;
- the network has never heard of it and the deadline has passed: `FAILED`.

`EXPIRED` is deliberately not final. If the customer approves late, the money
has moved, so the payment becomes `SUCCEEDED` and the ledger records it.

## 7. Reconciliation (`ReconciliationService`)

Reads everything the network says it collected and compares it with our
payments and with the float account in the ledger. It reports, and changes
nothing: paid but not recorded, recorded but not paid, a float that does not
match, or books that do not balance.

## 8. The tests

`IntegrationTest` starts the whole service on a random port against a real
PostgreSQL (the `embedded-postgres` library downloads and runs one), so
triggers, constraints and row locks are the real thing. `LedgerTests` and
`PaymentFlowTests` each read as a list of promises.

---

## Questions you should expect

**What is idempotency and how did you implement it?**
Doing something twice has the same effect as doing it once. The caller sends
an `Idempotency-Key`; a unique constraint on that column guarantees one
payment per key; a fingerprint of the request catches a key reused for
something different. See `PaymentService.create` and `findOrStart`.

**Two identical requests arrive at the same millisecond. What happens?**
Both look, both find nothing, both insert. The unique constraint lets one in.
The other catches the violation and reads the winner's row. Tested with ten
threads in `tenIdenticalRequestsAtOnceStillMakeOnePayment`.

**Why not just check "does it exist?" before inserting?**
Because between the check and the insert another request can slip in. Only
the database can make check-and-insert a single step.

**Why call the network outside the database transaction?**
A transaction holds locks and a connection. A network call can take seconds.
Holding one across the other exhausts the connection pool under load. It also
gives a clean recovery story: the payment is saved first, so nothing is lost
if the call or the service dies.

**The network call timed out. Did the customer get charged?**
Unknown, and the code treats it as unknown: the payment stays open and the
background check asks the network. Marking it failed would be a guess that
could lose track of real money.

**Why double-entry instead of a balance column?**
A balance column says what the number is; a ledger says why. Every movement
has a source and a destination, the whole thing must sum to zero, and any
error shows up as an imbalance instead of silently wrong numbers.

**Why enforce rules in the database when the code already does?**
The code is one way into the database. Scripts, migrations, another service
and people are others. Constraints hold for all of them.

**Why `SELECT ... FOR UPDATE` and not optimistic locking?**
Confirmations for one payment are rare but must be strictly ordered, and the
work is short. A row lock makes the second wait for the first, which is
simpler than detecting a conflict and retrying. The `@Version` column is
still there as a backstop.

**How do you know a confirmation really came from the network?**
An HMAC signature with a shared secret, compared in constant time so the
timing of a rejection reveals nothing.

**What happens if the service restarts mid-payment?**
Payments are saved before the network is called, confirmations are applied in
single transactions, and the background check resumes on start-up. Nothing
depends on memory.

**What would you add next?**
Authentication per merchant, outgoing webhooks through an outbox table,
refunds as reversing entries, and metrics on how long payments stay pending.

**What is the weakest part?**
The simulator. It models the failures I know about; a real network will have
its own. The `MobileMoneyProvider` interface is where that gets absorbed.
