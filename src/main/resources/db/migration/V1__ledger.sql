-- The ledger. Money is stored as whole minor units (ngwee), never as decimals.

create table account (
    id          uuid primary key,
    code        text not null unique,
    name        text not null,
    type        text not null check (type in ('ASSET', 'LIABILITY', 'EQUITY', 'REVENUE', 'EXPENSE')),
    currency    text not null check (currency ~ '^[A-Z]{3}$'),
    created_at  timestamptz not null default now()
);

-- One journal entry is one thing that happened, such as "tenant paid K1,500".
-- The reference is unique, so the same event can never be recorded twice.
create table journal_entry (
    id           uuid primary key,
    reference    text not null unique,
    description  text not null,
    created_at   timestamptz not null default now()
);

-- Each entry has two or more postings. Debits and credits must add up to the same total.
create table posting (
    id          bigserial primary key,
    entry_id    uuid not null references journal_entry (id),
    account_id  uuid not null references account (id),
    direction   text not null check (direction in ('DEBIT', 'CREDIT')),
    amount      bigint not null check (amount > 0)
);

create index posting_entry_idx on posting (entry_id);
create index posting_account_idx on posting (account_id);

-- Rule 1, enforced by the database itself: an entry must balance.
-- Checked when the transaction commits, after all of its postings are in.
create function check_entry_balanced() returns trigger as $$
declare
    difference bigint;
begin
    select coalesce(sum(case when direction = 'DEBIT' then amount else -amount end), 0)
      into difference
      from posting
     where entry_id = new.entry_id;
    if difference <> 0 then
        raise exception 'journal entry % does not balance (off by %)', new.entry_id, difference;
    end if;
    return null;
end;
$$ language plpgsql;

create constraint trigger posting_must_balance
    after insert on posting
    deferrable initially deferred
    for each row execute function check_entry_balanced();

-- Rule 2: the past is never rewritten. A mistake is fixed by a new entry that reverses it.
create function refuse_change() returns trigger as $$
begin
    raise exception 'ledger records cannot be changed or deleted';
end;
$$ language plpgsql;

create trigger posting_is_permanent before update or delete on posting
    for each row execute function refuse_change();

create trigger journal_entry_is_permanent before update or delete on journal_entry
    for each row execute function refuse_change();
