-- W3C traceparent of the request that wrote the message, so the relay can continue the same
-- trace when it publishes to Kafka later, on another thread.
alter table outbox_messages add column trace_parent varchar(64);
