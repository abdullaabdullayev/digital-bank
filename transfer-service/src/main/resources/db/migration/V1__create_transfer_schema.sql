create table transfers
(
    id                uuid primary key,
    source_account_id uuid           not null,
    target_account_id uuid           not null,
    amount            numeric(19, 2) not null check (amount > 0),
    currency          varchar(3)     not null,
    description       varchar(140),
    status            varchar(32)    not null,
    failure_reason    varchar(64),
    initiated_by      varchar(64)    not null,
    idempotency_key   varchar(64),
    version           bigint         not null default 0,
    created_at        timestamptz    not null,
    updated_at        timestamptz    not null,
    constraint transfer_accounts_differ check (source_account_id <> target_account_id),
    -- the same client retrying with the same key gets the original transfer back
    constraint uq_transfer_idempotency unique (initiated_by, idempotency_key)
);

create index idx_transfers_initiator on transfers (initiated_by, created_at desc);

create table outbox_messages
(
    id           uuid primary key,
    topic        varchar(255) not null,
    message_key  varchar(255),
    payload      text         not null,
    created_at   timestamptz  not null,
    published_at timestamptz
);

create index idx_outbox_unpublished on outbox_messages (created_at) where published_at is null;

create table processed_messages
(
    message_id   uuid        not null,
    consumer     varchar(64) not null,
    processed_at timestamptz not null,
    primary key (message_id, consumer)
);
