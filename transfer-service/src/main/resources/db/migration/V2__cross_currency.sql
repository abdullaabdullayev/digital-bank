-- Cross-currency transfers: what the target account receives, and the rate fixed at creation.
alter table transfers
    add column credit_amount   numeric(19, 2),
    add column credit_currency varchar(3),
    add column exchange_rate   numeric(19, 6);

update transfers
set credit_amount   = amount,
    credit_currency = currency
where credit_amount is null;

alter table transfers
    alter column credit_amount set not null,
    alter column credit_currency set not null,
    add constraint transfer_credit_positive check (credit_amount > 0),
    add constraint transfer_rate_when_converting
        check (credit_currency = currency or exchange_rate is not null);
