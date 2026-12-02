-- Transit accounts hold money between the debit and the credit step of a transfer saga.
insert into accounts (id, number, customer_id, type, currency, balance, status, version, opened_at)
values ('00000000-0000-0000-0001-000000000944', 'GL-TRANSIT-AZN', null, 'INTERNAL', 'AZN', 0, 'ACTIVE', 0, now()),
       ('00000000-0000-0000-0001-000000000840', 'GL-TRANSIT-USD', null, 'INTERNAL', 'USD', 0, 'ACTIVE', 0, now()),
       ('00000000-0000-0000-0001-000000000978', 'GL-TRANSIT-EUR', null, 'INTERNAL', 'EUR', 0, 'ACTIVE', 0, now());

-- Transactional outbox: written with the business change, published to Kafka by the relay.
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

-- Idempotent consumers: one row per message id already handled.
create table processed_messages
(
    message_id   uuid        not null,
    consumer     varchar(64) not null,
    processed_at timestamptz not null,
    primary key (message_id, consumer)
);
