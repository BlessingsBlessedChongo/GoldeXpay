# GoldeXpay

[![CI](https://github.com/BlessingsBlessedChongo/GoldeXpay/actions/workflows/ci.yml/badge.svg)](https://github.com/BlessingsBlessedChongo/GoldeXpay/actions/workflows/ci.yml)

A payments service that collects money from mobile money wallets and keeps a
double-entry ledger that is correct to the last ngwee, even when the network
it talks to is slow, repeats itself, stays silent or answers late.

Built with Java 17, Spring Boot 4 and PostgreSQL.

**Try it live: <https://goldexpay.onrender.com>** (free hosting, so the first visit after a quiet spell can take a minute or two to wake).

![The GoldeXpay control screen](docs/screenshot-control-screen.png)

> **No real money moves.** GoldeXpay talks to a mobile money network through one
> small interface. The network behind it today is a simulator that ships with
> the service, built to misbehave on demand. That is what makes every failure
> below testable and showable. Connecting a real network (MTN MoMo, Airtel
> Money) means writing one class.

## The problem

Taking a payment looks simple: ask the customer, get told "paid", record it.
The difficulty is that the network is another company's computer, reached over
the internet, and four things go wrong all the time:

| What goes wrong | What a naive system does | What GoldeXpay does |
|---|---|---|
| The app's request times out, so it sends it again | Charges the customer twice | Returns the same payment; the customer is asked once |
| The network sends "paid" twice | Records the money twice | Records it once |
| The network never sends "paid" | Leaves the payment stuck forever | Asks the network itself, then records it |
| The customer pays after we gave up waiting | Loses track of real money | Records it: the books follow the money |

Each row is a test in [`PaymentFlowTests`](src/test/java/app/goldexpay/payments/PaymentFlowTests.java),
and each can be triggered by hand from the control screen.

## Try it in one command

You need Java 17 or newer. Nothing else: no Docker, no database to install.

```bash
git clone https://github.com/BlessingsBlessedChongo/GoldeXpay.git
cd GoldeXpay
./mvnw spring-boot:test-run
```

Open <http://localhost:8080>. The command starts a throwaway PostgreSQL next
to the service, so every run begins with empty books.

Things to try on the control screen:

1. **Request a payment.** It turns to *Paid*, and the books on the right move:
   the float goes up by the full amount, split between what is owed to the
   merchant and the 1% fee.
2. **Choose "Confirmation sent twice"** and request another. The payment's
   story shows the repeat being ignored, and the books move once.
3. **Choose "Confirmation never sent"** and request another. It stays
   *Waiting*. Press **Check that everything agrees**: reconciliation reports
   that the customer paid but the payment is not recorded. Press **Ask the
   network about open payments** (the service also does this by itself) and
   it is put right.
4. **Press "App sends the same request again"** on any payment. Nothing new
   appears, because the request carries the same idempotency key.

![Reconciliation catching a lost confirmation](docs/screenshot-lost-confirmation.png)

## How a payment flows

```
 Your app                 GoldeXpay                         Mobile money network
    │                         │                                      │
    │ POST /api/payments      │                                      │
    │ Idempotency-Key: abc    │                                      │
    ├────────────────────────►│ 1. save payment (CREATED)            │
    │                         │ 2. ask the network ─────────────────►│ customer gets
    │                         │    payment becomes PENDING           │ a PIN prompt
    │◄────────────────────────┤                                      │
    │  201  status: PENDING   │                                      │
    │                         │ 3. signed confirmation ◄─────────────┤ "paid"
    │                         │    check signature                   │
    │                         │    lock the payment row              │
    │                         │    seen this message before? stop    │
    │                         │    write ledger entry + mark SUCCEEDED
    │                         │    (one database transaction)        │
    │ GET /api/payments/{id}  │                                      │
    ├────────────────────────►│                                      │
    │◄────────────────────────┤ 4. every few seconds: ask the        │
    │  status: SUCCEEDED      │    network about quiet payments ────►│
```

When a customer pays K100 with a 1% fee, the ledger entry is:

| Account | Debit | Credit | Meaning |
|---|---:|---:|---|
| `MOMO_FLOAT` (asset) | K100.00 | | Money now held at the network |
| `MERCHANT_PAYABLE` (liability) | | K99.00 | What we owe the merchant |
| `FEE_REVENUE` (revenue) | | K1.00 | What we keep |

## The guarantees, and where they are enforced

| Guarantee | In the code | In the database |
|---|---|---|
| Every ledger entry balances | `LedgerService` refuses it | A deferred constraint trigger refuses the commit |
| Ledger history is never changed | No update or delete exists | Triggers refuse `UPDATE` and `DELETE` |
| The same event is recorded once | Lookup by reference first | `UNIQUE` on `journal_entry.reference` |
| The same request makes one payment | Lookup by idempotency key | `UNIQUE` on `payment.idempotency_key` |
| A repeated confirmation is ignored | Event id check, then status check | `UNIQUE` on `provider_event.event_id` |
| Confirmations for one payment never interleave | `SELECT ... FOR UPDATE` on the payment row | Row lock |
| Payment status and ledger entry agree | Written in one transaction | Atomic commit |
| Confirmations cannot be forged | HMAC-SHA256 signature, constant-time compare | |
| Money is never rounded | Whole ngwee as `long` | `bigint`, `CHECK (amount > 0)` |

The rules live in the database as well as the code on purpose: a bug, a
script or a person with database access still cannot make the books lie.

## API

Interactive documentation is generated from the code and served at
<http://localhost:8080/swagger-ui.html>.

![The generated API documentation](docs/screenshot-api-docs.png)

Start a payment (amounts are whole ngwee, so `150000` is K1,500.00):

```bash
curl -X POST http://localhost:8080/api/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: 6f1c2a7e-rent-nov-room4" \
  -d '{"reference":"RENT-NOV-ROOM4","payer":"0977123456","amount":150000,"description":"November rent"}'
```

| Method | Path | What it does |
|---|---|---|
| `POST` | `/api/payments` | Start a payment (needs `Idempotency-Key`) |
| `GET` | `/api/payments/{id}` | One payment and its story |
| `GET` | `/api/payments` | The latest 50 payments |
| `POST` | `/api/payments/check` | Ask the network about open payments now |
| `POST` | `/api/webhooks/mobile-money` | Where the network sends signed confirmations |
| `GET` | `/api/reconciliation` | Check the network, payments and ledger agree |
| `GET` | `/api/ledger/accounts` | Every account with its balance |
| `GET` | `/api/ledger/trial-balance` | Total debits and credits |
| `POST` | `/api/ledger/entries` | Record a journal entry directly |
| `GET` | `/api/ledger/entries` | The latest journal entries |

Refusals come back as [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457)
problem details with a plain-language `detail`.

## Tests

```bash
./mvnw verify
```

23 tests run against a real PostgreSQL that the build downloads and starts by
itself, so they exercise the actual triggers and row locks, not a stand-in.
They include twenty identical ledger postings at the same instant, ten
identical payment requests at the same instant, forged confirmations, and
going around the service to tamper with the tables directly. The same command
runs on every push ([workflow](.github/workflows/ci.yml)), followed by a
Docker image build.

## Running it properly

With Docker:

```bash
docker compose up --build
```

Or against your own PostgreSQL:

```bash
./mvnw package -DskipTests
GOLDEXPAY_DB_URL=jdbc:postgresql://localhost:5432/goldexpay \
GOLDEXPAY_DB_USER=goldexpay \
GOLDEXPAY_DB_PASSWORD=change-me \
GOLDEXPAY_WEBHOOK_SECRET=a-long-random-secret \
java -jar target/goldexpay-0.1.0.jar
```

| Setting | Default | Meaning |
|---|---|---|
| `GOLDEXPAY_DB_URL`, `_USER`, `_PASSWORD` | local `goldexpay` database | Where the books are kept |
| `GOLDEXPAY_WEBHOOK_SECRET` | a development value | Shared with the network to sign confirmations |
| `GOLDEXPAY_PUBLIC_URL` | `http://localhost:<port>` | The address the network calls back |
| `goldexpay.fee-basis-points` | `100` | The fee: 100 is 1% |
| `goldexpay.payments.expire-after` | `PT2M` | How long a customer has to approve |
| `goldexpay.payments.check-after` | `PT10S` | Quiet time before asking the network |

Database tables are created and upgraded by Flyway from
[`src/main/resources/db/migration`](src/main/resources/db/migration).

## Project layout

```
src/main/java/app/goldexpay
├── ledger      accounts, journal entries, postings, balances
├── payments    the payment life cycle, background check, reconciliation
├── provider    the one interface to a mobile money network, and signatures
├── simulator   the pretend network and its controls
└── api         HTTP controllers and error handling
```

For a guided tour of the code, with the questions an interviewer is likely to
ask and where the answers live, read [docs/HOW_IT_WORKS.md](docs/HOW_IT_WORKS.md).

## What it does not do yet

- **Connect to a real network.** By design; see the note at the top.
- **Authenticate callers.** The payments API is open. A real deployment needs
  API keys per merchant before it is exposed.
- **Tell the calling app when a payment finishes.** Apps read the result with
  `GET /api/payments/{id}`. Outgoing webhooks, delivered through an outbox
  table, are the next step.
- **Refunds and payouts.** Collections only. A refund is a new, reversing
  ledger entry, which the ledger already supports.
- **More than one merchant or currency.** One merchant account, kwacha only.

## Licence

MIT. See [LICENSE](LICENSE).
