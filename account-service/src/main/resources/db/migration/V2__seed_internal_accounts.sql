-- The bank's cash accounts: the counterpart of every deposit and withdrawal, one per currency.
insert into accounts (id, number, customer_id, type, currency, balance, status, version, opened_at)
values ('00000000-0000-0000-0000-000000000944', 'GL-CASH-AZN', null, 'INTERNAL', 'AZN', 0, 'ACTIVE', 0, now()),
       ('00000000-0000-0000-0000-000000000840', 'GL-CASH-USD', null, 'INTERNAL', 'USD', 0, 'ACTIVE', 0, now()),
       ('00000000-0000-0000-0000-000000000978', 'GL-CASH-EUR', null, 'INTERNAL', 'EUR', 0, 'ACTIVE', 0, now());
