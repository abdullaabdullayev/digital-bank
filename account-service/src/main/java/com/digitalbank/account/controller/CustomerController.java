package com.digitalbank.account.controller;

import com.digitalbank.account.dto.AccountResponse;
import com.digitalbank.account.dto.CreateCustomerRequest;
import com.digitalbank.account.dto.CustomerResponse;
import com.digitalbank.account.dto.UpdateContactRequest;
import com.digitalbank.account.model.Customer;
import com.digitalbank.common.security.Roles;
import com.digitalbank.account.service.AccountService;
import com.digitalbank.account.service.CustomerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/customers")
@Tag(name = "Customers")
public class CustomerController {

    private final CustomerService customerService;
    private final AccountService accountService;

    public CustomerController(CustomerService customerService, AccountService accountService) {
        this.customerService = customerService;
        this.accountService = accountService;
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('CUSTOMER', 'TELLER', 'ADMIN')")
    @Operation(summary = "Register a customer",
            description = "Staff register anyone (optionally linking a login); a customer registers only themselves")
    public ResponseEntity<CustomerResponse> register(@Valid @RequestBody CreateCustomerRequest request,
                                                     Authentication authentication) {
        String login = Roles.isStaff(authentication) ? request.keycloakUserId() : authentication.getName();
        Customer customer = customerService.register(request, login);
        return ResponseEntity.created(URI.create("/api/v1/customers/" + customer.getId()))
                .body(CustomerResponse.from(customer));
    }

    @GetMapping("/me")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(summary = "The caller's own customer profile")
    public CustomerResponse me(Authentication authentication) {
        return customerService.viewByLogin(authentication.getName());
    }

    @GetMapping("/{id}")
    @PreAuthorize("@accessGuard.canReadCustomer(#id, authentication)")
    @Operation(summary = "Get a customer")
    public CustomerResponse get(@PathVariable UUID id) {
        return customerService.view(id);
    }

    @PutMapping("/{id}/contact")
    @PreAuthorize("@accessGuard.canReadCustomer(#id, authentication)")
    @Operation(summary = "Update name and e-mail", description = "Owner or staff; evicts the cached profile")
    public CustomerResponse updateContact(@PathVariable UUID id, @Valid @RequestBody UpdateContactRequest request) {
        return customerService.updateContact(id, request);
    }

    @GetMapping("/{id}/accounts")
    @PreAuthorize("@accessGuard.canReadCustomer(#id, authentication)")
    @Operation(summary = "List a customer's accounts")
    public List<AccountResponse> accounts(@PathVariable UUID id) {
        return accountService.listForCustomer(id).stream().map(AccountResponse::from).toList();
    }
}
