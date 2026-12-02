package com.digitalbank.account.service;

import com.digitalbank.account.dto.CreateCustomerRequest;
import com.digitalbank.account.exception.AccountErrorCode;
import com.digitalbank.account.model.Customer;
import com.digitalbank.account.repository.CustomerRepository;
import com.digitalbank.common.error.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

@Service
public class CustomerService {

    private final CustomerRepository customers;

    public CustomerService(CustomerRepository customers) {
        this.customers = customers;
    }

    /**
     * @param keycloakUserId login to link the customer to, or {@code null} for a branch-only customer
     */
    @Transactional
    public Customer register(CreateCustomerRequest request, String keycloakUserId) {
        if (customers.existsByNationalIdOrEmail(request.nationalId().toUpperCase(), request.email().toLowerCase())
                || (keycloakUserId != null && customers.existsByKeycloakUserId(keycloakUserId))) {
            throw new BusinessException(AccountErrorCode.CUSTOMER_ALREADY_EXISTS,
                    "A customer with this national ID, e-mail or login is already registered");
        }
        return customers.save(new Customer(request.nationalId(), request.firstName(), request.lastName(),
                request.email(), keycloakUserId));
    }

    @Transactional(readOnly = true)
    public Customer get(UUID id) {
        return customers.findById(id).orElseThrow(() -> new BusinessException(
                AccountErrorCode.CUSTOMER_NOT_FOUND, "Customer " + id + " does not exist",
                Map.of("customerId", id)));
    }

    @Transactional(readOnly = true)
    public Customer getByKeycloakUserId(String keycloakUserId) {
        return customers.findByKeycloakUserId(keycloakUserId).orElseThrow(() -> new BusinessException(
                AccountErrorCode.CUSTOMER_NOT_FOUND, "No customer profile is linked to this login yet"));
    }
}
