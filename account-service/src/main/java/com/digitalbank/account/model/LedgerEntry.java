package com.digitalbank.account.model;

import com.digitalbank.common.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.UUID;

/** One line of a {@link Posting}: a debit or credit of a single account. Immutable once written. */
@Entity
@Table(name = "ledger_entries")
public class LedgerEntry {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "posting_id")
    private Posting posting;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id")
    private Account account;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 6)
    private EntryDirection direction;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    /** Account balance right after this entry, so a statement needs no running-sum query. */
    @Column(name = "balance_after", nullable = false, precision = 19, scale = 2)
    private BigDecimal balanceAfter;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected LedgerEntry() {
        // for JPA
    }

    /** Applies the entry to the account balance and attaches it to the posting. */
    public static LedgerEntry apply(Posting posting, Account account, EntryDirection direction, Money amount) {
        if (direction == EntryDirection.CREDIT) {
            account.credit(amount);
        } else {
            account.debit(amount);
        }
        LedgerEntry entry = new LedgerEntry();
        entry.id = UUID.randomUUID();
        entry.posting = posting;
        entry.account = account;
        entry.direction = direction;
        entry.amount = amount.amount();
        entry.currency = amount.currency().getCurrencyCode();
        entry.balanceAfter = account.getBalance().amount();
        entry.createdAt = posting.getCreatedAt();
        posting.addEntry(entry);
        return entry;
    }

    public UUID getId() {
        return id;
    }

    public Posting getPosting() {
        return posting;
    }

    public Account getAccount() {
        return account;
    }

    public EntryDirection getDirection() {
        return direction;
    }

    public Money getAmount() {
        return new Money(amount, Currency.getInstance(currency));
    }

    public Money getBalanceAfter() {
        return new Money(balanceAfter, Currency.getInstance(currency));
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
