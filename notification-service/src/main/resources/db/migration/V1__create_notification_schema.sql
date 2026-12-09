create table notifications
(
    id          uuid primary key,
    recipient   varchar(64)  not null,
    type        varchar(32)  not null,
    title       varchar(100) not null,
    message     varchar(500) not null,
    transfer_id uuid,
    read_at     timestamptz,
    created_at  timestamptz  not null,
    -- one notification per transfer outcome, even if the event is delivered again
    constraint uq_notification_transfer unique (transfer_id, type)
);

create index idx_notifications_inbox on notifications (recipient, created_at desc);
create index idx_notifications_unread on notifications (recipient) where read_at is null;

-- required by the shared messaging module (outbox relay and idempotent consumers)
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
