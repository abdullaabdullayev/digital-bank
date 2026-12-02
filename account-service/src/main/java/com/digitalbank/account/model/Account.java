package com.digitalbank.account.model;

import com.digitalbank.account.exception.AccountErrorCode;
import com.digitalbank.common.error.BusinessException;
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
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A ledger account.
 * <p>
 * The {@code balance} column is a running total of the account's ledger entries; it is changed only
 * by {@link #credit(Money)} and {@link #debit(Money)}, which the ledger calls while it writes the
 * matching entries in the same transaction. {@link Version @Version} gives optimistic locking: if two
 * requests change the same account concurrently, the second commit fails instead of silently
 * overwriting the first balance (a lost update).
 */
@Entity
@Table(name = "accounts")
public class Account {

    @Id
    private UUID id;

    /** IBAN for customer accounts, a ledger code such as {@code GL-CASH-AZN} for internal ones. */
    @Column(nullable = false, unique = true, length = 34)
    private String number;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    private Customer customer;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AccountType type;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal balance;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AccountStatus status;

    @Version
    private long version;

    @Column(name = "opened_at", nullable = false, updatable = false)
    private Instant openedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    protected Account() {
        // for JPA
    }

    private Account(String number, Customer customer, AccountType type, Currency currency) {
        this.id = UUID.randomUUID();
        this.number = Objects.requireNonNull(number);
        this.customer = customer;
        this.type = type;
        this.currency = currency.getCurrencyCode();
        this.balance = Money.zero(currency).amount();
        this.status = AccountStatus.ACTIVE;
        this.openedAt = Instant.now();
    }

    public static Account openFor(Customer customer, String iban, Currency currency) {
        return new Account(iban, Objects.requireNonNull(customer), AccountType.CUSTOMER, currency);
    }

    public static Account internal(String code, Currency currency) {
        return new Account(code, null, AccountType.INTERNAL, currency);
    }

    /** Increases the balance. Called only by {@link LedgerEntry#apply}, which records the matching entry. */
    public void credit(Money amount) {
        requirePositiveSameCurrency(amount);
        requireActive();
        balance = getBalance().add(amount).amount();
    }

    /** Decreases the balance; customer accounts cannot be overdrawn. */
    public void debit(Money amount) {
        requirePositiveSameCurrency(amount);
        requireActive();
        Money current = getBalance();
        if (type == AccountType.CUSTOMER && amount.isGreaterThan(current)) {
            throw new BusinessException(AccountErrorCode.INSUFFICIENT_FUNDS,
                    "Account " + number + " has " + current + ", " + amount + " requested",
                    Map.of("accountNumber", number));
        }
        balance = current.subtract(amount).amount();
    }

    public void close() {
        requireActive();
        if (type != AccountType.CUSTOMER) {
            throw new IllegalStateException("Internal accounts cannot be closed");
        }
        if (balance.signum() != 0) {
            throw new BusinessException(AccountErrorCode.NON_ZERO_BALANCE,
                    "Account " + number + " still holds " + getBalance() + "; withdraw it before closing",
                    Map.of("accountNumber", number));
        }
        status = AccountStatus.CLOSED;
        closedAt = Instant.now();
    }

    private void requireActive() {
        if (status != AccountStatus.ACTIVE) {
            throw new BusinessException(AccountErrorCode.ACCOUNT_NOT_ACTIVE,
                    "Account " + number + " is " + status, Map.of("accountNumber", number));
        }
    }

    private void requirePositiveSameCurrency(Money amount) {
        Objects.requireNonNull(amount, "amount must not be null");
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("amount must be positive");
        }
        if (!amount.currency().getCurrencyCode().equals(currency)) {
            throw new BusinessException(AccountErrorCode.CURRENCY_MISMATCH,
                    "Account " + number + " is in " + currency + ", got " + amount.currency(),
                    Map.of("accountNumber", number));
        }
    }

    public Money getBalance() {
        return new Money(balance, getCurrency());
    }

    public Currency getCurrency() {
        return Currency.getInstance(currency);
    }

    public UUID getId() {
        return id;
    }

    public String getNumber() {
        return number;
    }

    public Customer getCustomer() {
        return customer;
    }

    public AccountType getType() {
        return type;
    }

    public AccountStatus getStatus() {
        return status;
    }

    public long getVersion() {
        return version;
    }

    public Instant getOpenedAt() {
        return openedAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }
}
