package com.digitalbank.account.controller;

import com.digitalbank.account.dto.AccountResponse;
import com.digitalbank.account.dto.BalanceResponse;
import com.digitalbank.account.dto.LedgerEntryResponse;
import com.digitalbank.account.dto.MoneyOperationRequest;
import com.digitalbank.account.dto.OpenAccountRequest;
import com.digitalbank.account.dto.PageResponse;
import com.digitalbank.account.model.Account;
import com.digitalbank.account.service.AccountService;
import com.digitalbank.common.money.Money;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

/**
 * Access rules: customers read their own accounts and may open accounts for themselves; cash
 * operations and closing an account happen at a branch, so they need the TELLER or ADMIN role.
 */
@RestController
@RequestMapping("/api/v1/accounts")
@Tag(name = "Accounts")
public class AccountController {

    private static final String STAFF = "hasAnyRole('TELLER', 'ADMIN')";

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @PostMapping
    @PreAuthorize("@accessGuard.canReadCustomer(#request.customerId(), authentication)")
    @Operation(summary = "Open an account", description = "Creates an account with a new AZ IBAN and a zero balance")
    public ResponseEntity<AccountResponse> open(@Valid @RequestBody OpenAccountRequest request) {
        Account account = accountService.open(request.customerId(), request.currency());
        return ResponseEntity.created(URI.create("/api/v1/accounts/" + account.getId()))
                .body(AccountResponse.from(account));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@accessGuard.canReadAccount(#id, authentication)")
    @Operation(summary = "Get an account")
    public AccountResponse get(@PathVariable UUID id) {
        return AccountResponse.from(accountService.get(id));
    }

    @GetMapping("/{id}/balance")
    @PreAuthorize("@accessGuard.canReadAccount(#id, authentication)")
    @Operation(summary = "Get the current balance")
    public BalanceResponse balance(@PathVariable UUID id) {
        return BalanceResponse.from(accountService.get(id));
    }

    @PostMapping("/{id}/deposits")
    @PreAuthorize(STAFF)
    @Operation(summary = "Deposit cash", description = "Teller operation: debits the bank cash account and credits this account")
    public LedgerEntryResponse deposit(@PathVariable UUID id, @Valid @RequestBody MoneyOperationRequest request) {
        Account account = accountService.get(id);
        return LedgerEntryResponse.from(accountService.deposit(id, money(request, account), request.description()));
    }

    @PostMapping("/{id}/withdrawals")
    @PreAuthorize(STAFF)
    @Operation(summary = "Withdraw cash", description = "Teller operation; fails with INSUFFICIENT_FUNDS if the balance is too low")
    public LedgerEntryResponse withdraw(@PathVariable UUID id, @Valid @RequestBody MoneyOperationRequest request) {
        Account account = accountService.get(id);
        return LedgerEntryResponse.from(accountService.withdraw(id, money(request, account), request.description()));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize(STAFF)
    @Operation(summary = "Close an account", description = "Only accounts with a zero balance can be closed")
    public AccountResponse close(@PathVariable UUID id) {
        return AccountResponse.from(accountService.close(id));
    }

    @GetMapping("/{id}/entries")
    @PreAuthorize("@accessGuard.canReadAccount(#id, authentication)")
    @Operation(summary = "Account statement", description = "Ledger entries, newest first")
    public PageResponse<LedgerEntryResponse> entries(@PathVariable UUID id,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "20") int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100));
        return PageResponse.from(accountService.statement(id, pageable), LedgerEntryResponse::from);
    }

    private static Money money(MoneyOperationRequest request, Account account) {
        return new Money(request.amount(), account.getCurrency());
    }
}
