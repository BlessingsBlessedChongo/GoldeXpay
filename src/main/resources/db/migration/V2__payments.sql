-- Payments: a request to collect money from a customer's mobile money wallet.

create table payment (
    id               uuid primary key,
    -- Sent by the calling app. The same key always returns the same payment,
    -- so a retried request can never charge a customer twice.
    idempotency_key  text not null unique,
    -- What the first request with that key asked for, to spot a key reused for something else.
    fingerprint      text not null,
    reference        text not null,
    payer            text not null,
    amount           bigint not null check (amount > 0),
    currency         text not null,
    description      text not null,
    status           text not null check (status in ('CREATED', 'PENDING', 'SUCCEEDED', 'FAILED', 'EXPIRED')),
    provider_ref     text,
    failure_reason   text,
    created_at       timestamptz not null,
    updated_at       timestamptz not null,
    expires_at       timestamptz not null,
    version          bigint not null default 0
);

create index payment_status_idx on payment (status, updated_at);

-- Every confirmation the network sends, kept once. A repeat of the same event is recognised here.
create table provider_event (
    id           bigserial primary key,
    event_id     text not null unique,
    payment_id   uuid not null references payment (id),
    status       text not null,
    reason       text,
    outcome      text not null,
    received_at  timestamptz not null
);

-- The story of each payment in plain words, for support staff and for the demo screen.
create table payment_event (
    id          bigserial primary key,
    payment_id  uuid not null references payment (id),
    at          timestamptz not null,
    kind        text not null,
    detail      text not null
);

create index payment_event_payment_idx on payment_event (payment_id, id);
