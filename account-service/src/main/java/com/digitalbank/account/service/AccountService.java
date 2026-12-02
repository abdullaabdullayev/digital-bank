package com.digitalbank.account.service;

import com.digitalbank.account.config.BankProperties;
import com.digitalbank.account.exception.AccountErrorCode;
import com.digitalbank.account.iban.IbanGenerator;
import com.digitalbank.account.model.Account;
import com.digitalbank.account.model.AccountType;
import com.digitalbank.account.model.Customer;
import com.digitalbank.account.model.LedgerEntry;
import com.digitalbank.account.model.PostingType;
import com.digitalbank.account.repository.AccountRepository;
import com.digitalbank.account.repository.LedgerEntryRepository;
import com.digitalbank.common.error.BusinessException;
import com.digitalbank.common.messaging.TransferCommand;
import com.digitalbank.common.messaging.TransferCommandType;
import com.digitalbank.common.money.Money;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AccountService {

    private final AccountRepository accounts;
    private final LedgerEntryRepository entries;
    private final CustomerService customerService;
    private final LedgerService ledger;
    private final IbanGenerator ibanGenerator;
    private final BankProperties bank;

    public AccountService(AccountRepository accounts, LedgerEntryRepository entries,
                          CustomerService customerService, LedgerService ledger,
                          IbanGenerator ibanGenerator, BankProperties bank) {
        this.accounts = accounts;
        this.entries = entries;
        this.customerService = customerService;
        this.ledger = ledger;
        this.ibanGenerator = ibanGenerator;
        this.bank = bank;
    }

    @Transactional
    public Account open(UUID customerId, String currencyCode) {
        Customer customer = customerService.get(customerId);
        Currency currency = supportedCurrency(currencyCode);
        String iban = ibanGenerator.generate(accounts.nextAccountSequence());
        return accounts.save(Account.openFor(customer, iban, currency));
    }

    @Transactional(readOnly = true)
    public Account get(UUID id) {
        return accounts.findById(id)
                .filter(a -> a.getType() == AccountType.CUSTOMER)
                .orElseThrow(() -> new BusinessException(AccountErrorCode.ACCOUNT_NOT_FOUND,
                        "Account " + id + " does not exist", Map.of("accountId", id)));
    }

    @Transactional(readOnly = true)
    public List<Account> listForCustomer(UUID customerId) {
        customerService.get(customerId);
        return accounts.findAllByCustomerIdOrderByOpenedAt(customerId);
    }

    @Transactional
    public LedgerEntry deposit(UUID accountId, Money amount, String description) {
        Account account = get(accountId);
        Account cash = cashAccount(account.getCurrency());
        return customerEntry(ledger.transfer(PostingType.DEPOSIT, description, cash, account, amount).getEntries(), account);
    }

    @Transactional
    public LedgerEntry withdraw(UUID accountId, Money amount, String description) {
        Account account = get(accountId);
        Account cash = cashAccount(account.getCurrency());
        return customerEntry(ledger.transfer(PostingType.WITHDRAWAL, description, account, cash, amount).getEntries(), account);
    }

    @Transactional
    public Account close(UUID accountId) {
        Account account = get(accountId);
        account.close();
        accounts.flush();
        return account;
    }

    @Transactional(readOnly = true)
    public Page<LedgerEntry> statement(UUID accountId, Pageable pageable) {
        get(accountId);
        return entries.findByAccountIdOrderByCreatedAtDescIdDesc(accountId, pageable);
    }

    /**
     * Executes one step of a transfer saga. Money moves between the customer account and the
     * bank's transit account, so between the debit and the credit step it is never "in the air":
     * the ledger always balances.
     *
     * @throws BusinessException when the step must be rejected (unknown or closed account, wrong
     *                           owner or currency, insufficient funds); nothing is changed then
     */
    @Transactional
    public void applyTransferCommand(TransferCommand command) {
        Account account = get(command.accountId());
        if (command.type() == TransferCommandType.DEBIT && command.requiredOwner() != null
                && (account.getCustomer() == null
                    || !command.requiredOwner().equals(account.getCustomer().getKeycloakUserId()))) {
            throw new BusinessException(AccountErrorCode.NOT_ACCOUNT_OWNER,
                    "Account " + account.getNumber() + " does not belong to the transfer initiator");
        }
        Money amount = new Money(command.amount(), supportedCurrency(command.currency()));
        Account transit = internalAccount("GL-TRANSIT-", amount.currency());
        String description = "Transfer " + command.transferId();
        switch (command.type()) {
            case DEBIT -> ledger.transfer(PostingType.TRANSFER_DEBIT, description, account, transit, amount);
            case CREDIT -> ledger.transfer(PostingType.TRANSFER_CREDIT, description, transit, account, amount);
            case REFUND -> ledger.transfer(PostingType.TRANSFER_REFUND, description, transit, account, amount);
        }
    }

    private Currency supportedCurrency(String code) {
        Currency currency;
        try {
            currency = Currency.getInstance(code.toUpperCase());
        } catch (IllegalArgumentException ex) {
            currency = null;
        }
        if (currency == null || !bank.supportedCurrencies().contains(currency)) {
            throw new BusinessException(AccountErrorCode.UNSUPPORTED_CURRENCY,
                    "Currency " + code + " is not supported; use one of " + bank.supportedCurrencies());
        }
        return currency;
    }

    private Account cashAccount(Currency currency) {
        return internalAccount("GL-CASH-", currency);
    }

    private Account internalAccount(String prefix, Currency currency) {
        String code = prefix + currency.getCurrencyCode();
        return accounts.lockInternalAccount(code)
                .orElseThrow(() -> new IllegalStateException("Internal account " + code + " is missing"));
    }

    private static LedgerEntry customerEntry(List<LedgerEntry> postingEntries, Account account) {
        return postingEntries.stream()
                .filter(e -> e.getAccount().getId().equals(account.getId()))
                .findFirst()
                .orElseThrow();
    }
}
