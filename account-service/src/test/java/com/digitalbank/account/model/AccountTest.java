package com.digitalbank.account.model;

import com.digitalbank.account.exception.AccountErrorCode;
import com.digitalbank.common.error.BusinessException;
import com.digitalbank.common.money.Money;
import org.junit.jupiter.api.Test;

import java.util.Currency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccountTest {

    private static final Currency AZN = Currency.getInstance("AZN");

    private final Customer customer = new Customer("5ABC12D", "Ali", "Aliyev", "ali@example.com");

    @Test
    void newAccountIsActiveWithZeroBalance() {
        Account account = Account.openFor(customer, "AZ00TEST", AZN);

        assertThat(account.getStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(account.getBalance()).isEqualTo(Money.of("0", "AZN"));
    }

    @Test
    void creditAndDebitChangeBalance() {
        Account account = Account.openFor(customer, "AZ00TEST", AZN);

        account.credit(Money.of("100.00", "AZN"));
        account.debit(Money.of("30.50", "AZN"));

        assertThat(account.getBalance()).isEqualTo(Money.of("69.50", "AZN"));
    }

    @Test
    void customerAccountCannotBeOverdrawn() {
        Account account = Account.openFor(customer, "AZ00TEST", AZN);
        account.credit(Money.of("10", "AZN"));

        assertThatThrownBy(() -> account.debit(Money.of("10.01", "AZN")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(AccountErrorCode.INSUFFICIENT_FUNDS));
        assertThat(account.getBalance()).isEqualTo(Money.of("10", "AZN"));
    }

    @Test
    void internalAccountMayGoNegative() {
        Account cash = Account.internal("GL-CASH-AZN", AZN);

        cash.debit(Money.of("500", "AZN"));

        assertThat(cash.getBalance()).isEqualTo(Money.of("-500", "AZN"));
    }

    @Test
    void rejectsOtherCurrencyAndNonPositiveAmounts() {
        Account account = Account.openFor(customer, "AZ00TEST", AZN);

        assertThatThrownBy(() -> account.credit(Money.of("5", "USD")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(AccountErrorCode.CURRENCY_MISMATCH));
        assertThatThrownBy(() -> account.credit(Money.of("0", "AZN")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void closesOnlyWithZeroBalanceAndThenRejectsPostings() {
        Account account = Account.openFor(customer, "AZ00TEST", AZN);
        account.credit(Money.of("1", "AZN"));

        assertThatThrownBy(account::close)
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(AccountErrorCode.NON_ZERO_BALANCE));

        account.debit(Money.of("1", "AZN"));
        account.close();

        assertThat(account.getStatus()).isEqualTo(AccountStatus.CLOSED);
        assertThat(account.getClosedAt()).isNotNull();
        assertThatThrownBy(() -> account.credit(Money.of("1", "AZN")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(AccountErrorCode.ACCOUNT_NOT_ACTIVE));
    }

    @Test
    void ledgerEntryRecordsBalanceAfterAndJoinsPosting() {
        Account account = Account.openFor(customer, "AZ00TEST", AZN);
        Account cash = Account.internal("GL-CASH-AZN", AZN);
        Posting posting = new Posting(PostingType.DEPOSIT, "test");

        LedgerEntry.apply(posting, cash, EntryDirection.DEBIT, Money.of("25", "AZN"));
        LedgerEntry credit = LedgerEntry.apply(posting, account, EntryDirection.CREDIT, Money.of("25", "AZN"));

        assertThat(credit.getBalanceAfter()).isEqualTo(Money.of("25", "AZN"));
        assertThat(posting.getEntries()).hasSize(2);
        assertThat(account.getBalance().add(cash.getBalance())).isEqualTo(Money.of("0", "AZN"));
    }
}
