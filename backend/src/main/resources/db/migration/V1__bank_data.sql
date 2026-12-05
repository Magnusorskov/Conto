-- Slice 1: where bank data lands. Virtual accounts, categories and splits come in later migrations
-- (see docs/erd.md for the full planned model).

-- One consent at a bank through a provider (an Enable Banking session). Renewed every ~180 days,
-- so an account is linked to many connections over time.
create table bank_connection (
    id           bigint generated always as identity primary key,
    provider     text        not null,                -- 'enablebanking'
    external_id  text        not null,                -- the provider's session id
    valid_until  timestamptz not null,
    created_at   timestamptz not null default now(),
    unique (provider, external_id)
);

-- A real money container: a bank account, or "Cash" for manual entries.
create table account (
    id                  bigint generated always as identity primary key,
    name                text   not null,
    kind                text   not null check (kind in ('CHECKING', 'SAVINGS', 'CASH')),
    ownership           text   not null check (ownership in ('JOINT', 'PERSONAL')),
    currency            text   not null default 'DKK' check (length(currency) = 3),
    -- Bank-linked accounts only. The IBAN is the stable identity: provider account ids change
    -- with every new consent, so we look accounts up by IBAN and update the current id.
    iban                text unique,
    connection_id       bigint references bank_connection (id),
    provider_account_id text,
    created_at          timestamptz not null default now(),
    check ((kind = 'CASH') = (iban is null))
);

-- Every money movement on a real account, from the bank or entered by hand.
-- How it is split across virtual accounts and categories is stored separately (later slice).
create table account_transaction (
    id                bigint generated always as identity primary key,
    account_id        bigint        not null references account (id),
    source            text          not null check (source in ('BANK', 'MANUAL', 'RECEIPT')),
    external_id       text,                       -- bank reference (entry_reference); dedup key
    amount            numeric(14, 2) not null,    -- negative = money out
    currency          text          not null check (length(currency) = 3),
    counterparty_name text,
    description       text          not null,
    booking_date      date,
    value_date        date,
    status            text          not null check (status in ('BOOKED', 'PENDING')),
    note              text,                       -- personal note, set in the app
    raw               jsonb,                      -- provider JSON, unchanged (bank rows only)
    created_at        timestamptz   not null default now(),
    updated_at        timestamptz   not null default now(),
    check ((source = 'BANK') = (raw is not null))
);

-- A bank reference appears once per account. Pending rows without a reference are replaced on each sync.
create unique index account_transaction_external_id
    on account_transaction (account_id, external_id)
    where external_id is not null;

create index account_transaction_booking_date on account_transaction (account_id, booking_date desc);
