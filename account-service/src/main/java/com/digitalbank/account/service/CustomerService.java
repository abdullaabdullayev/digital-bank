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

    @Transactional
    public Customer register(CreateCustomerRequest request) {
        if (customers.existsByNationalIdOrEmail(request.nationalId().toUpperCase(), request.email().toLowerCase())) {
            throw new BusinessException(AccountErrorCode.CUSTOMER_ALREADY_EXISTS,
                    "A customer with this national ID or e-mail is already registered");
        }
        return customers.save(new Customer(
                request.nationalId(), request.firstName(), request.lastName(), request.email()));
    }

    @Transactional(readOnly = true)
    public Customer get(UUID id) {
        return customers.findById(id).orElseThrow(() -> new BusinessException(
                AccountErrorCode.CUSTOMER_NOT_FOUND, "Customer " + id + " does not exist",
                Map.of("customerId", id)));
    }
}
