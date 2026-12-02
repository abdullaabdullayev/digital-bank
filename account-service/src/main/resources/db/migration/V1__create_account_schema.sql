create table customers
(
    id          uuid primary key,
    national_id varchar(7)   not null unique,
    first_name  varchar(100) not null,
    last_name   varchar(100) not null,
    email       varchar(254) not null unique,
    created_at  timestamptz  not null
);

create sequence account_number_seq start with 1000001;

create table accounts
(
    id          uuid primary key,
    number      varchar(34)    not null unique,
    customer_id uuid references customers (id),
    type        varchar(16)    not null check (type in ('CUSTOMER', 'INTERNAL')),
    currency    varchar(3)     not null,
    balance     numeric(19, 2) not null,
    status      varchar(16)    not null check (status in ('ACTIVE', 'CLOSED')),
    version     bigint         not null default 0,
    opened_at   timestamptz    not null,
    closed_at   timestamptz,
    -- customer accounts must have an owner and can never be overdrawn, even if a code path is wrong
    constraint customer_account_has_owner check (type = 'INTERNAL' or customer_id is not null),
    constraint customer_account_not_negative check (type = 'INTERNAL' or balance >= 0)
);

create index idx_accounts_customer on accounts (customer_id);

create table postings
(
    id          uuid primary key,
    type        varchar(32) not null,
    description varchar(140),
    created_at  timestamptz not null
);

create table ledger_entries
(
    id            uuid primary key,
    posting_id    uuid           not null references postings (id),
    account_id    uuid           not null references accounts (id),
    direction     varchar(6)     not null check (direction in ('DEBIT', 'CREDIT')),
    amount        numeric(19, 2) not null check (amount > 0),
    currency      varchar(3)     not null,
    balance_after numeric(19, 2) not null,
    created_at    timestamptz    not null
);

create index idx_ledger_entries_account on ledger_entries (account_id, created_at desc);
create index idx_ledger_entries_posting on ledger_entries (posting_id);
