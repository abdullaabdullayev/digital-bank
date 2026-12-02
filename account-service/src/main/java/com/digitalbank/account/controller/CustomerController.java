package com.digitalbank.account.controller;

import com.digitalbank.account.dto.AccountResponse;
import com.digitalbank.account.dto.CreateCustomerRequest;
import com.digitalbank.account.dto.CustomerResponse;
import com.digitalbank.account.model.Customer;
import com.digitalbank.account.service.AccountService;
import com.digitalbank.account.service.CustomerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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
    @Operation(summary = "Register a customer")
    public ResponseEntity<CustomerResponse> register(@Valid @RequestBody CreateCustomerRequest request) {
        Customer customer = customerService.register(request);
        return ResponseEntity.created(URI.create("/api/v1/customers/" + customer.getId()))
                .body(CustomerResponse.from(customer));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a customer")
    public CustomerResponse get(@PathVariable UUID id) {
        return CustomerResponse.from(customerService.get(id));
    }

    @GetMapping("/{id}/accounts")
    @Operation(summary = "List a customer's accounts")
    public List<AccountResponse> accounts(@PathVariable UUID id) {
        return accountService.listForCustomer(id).stream().map(AccountResponse::from).toList();
    }
}
