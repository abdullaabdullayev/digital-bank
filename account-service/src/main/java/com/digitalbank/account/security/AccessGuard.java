package com.digitalbank.account.security;

import com.digitalbank.account.repository.AccountRepository;
import com.digitalbank.account.repository.CustomerRepository;
import com.digitalbank.common.security.Roles;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Ownership checks used in {@code @PreAuthorize} expressions, e.g.
 * {@code @accessGuard.canReadAccount(#id, authentication)}.
 * <p>
 * Staff may access everything. A customer may access only data linked to their own login
 * (token {@code sub}). For anything else the answer is "no", without revealing whether the
 * resource exists, so ids cannot be probed.
 */
@Component("accessGuard")
public class AccessGuard {

    private final CustomerRepository customers;
    private final AccountRepository accounts;

    public AccessGuard(CustomerRepository customers, AccountRepository accounts) {
        this.customers = customers;
        this.accounts = accounts;
    }

    public boolean canReadCustomer(UUID customerId, Authentication authentication) {
        return Roles.isStaff(authentication)
                || (customerId != null && customers.existsByIdAndKeycloakUserId(customerId, authentication.getName()));
    }

    public boolean canReadAccount(UUID accountId, Authentication authentication) {
        return Roles.isStaff(authentication)
                || (accountId != null && accounts.existsByIdAndCustomerKeycloakUserId(accountId, authentication.getName()));
    }
}
