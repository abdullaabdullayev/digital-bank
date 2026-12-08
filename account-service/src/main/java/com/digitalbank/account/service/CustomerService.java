package com.digitalbank.account.service;

import com.digitalbank.account.config.CacheConfig;
import com.digitalbank.account.dto.CreateCustomerRequest;
import com.digitalbank.account.dto.CustomerResponse;
import com.digitalbank.account.dto.UpdateContactRequest;
import com.digitalbank.account.exception.AccountErrorCode;
import com.digitalbank.account.model.Customer;
import com.digitalbank.account.repository.CustomerRepository;
import com.digitalbank.common.error.BusinessException;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class CustomerService {

    private final CustomerRepository customers;
    private final CacheManager cacheManager;

    public CustomerService(CustomerRepository customers, CacheManager cacheManager) {
        this.customers = customers;
        this.cacheManager = cacheManager;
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
        return customers.findById(id).orElseThrow(() -> notFound(id));
    }

    /** Customer profile for API responses, cached in Redis (see {@link CacheConfig}). */
    @Cacheable(cacheNames = CacheConfig.CUSTOMERS, key = "#id")
    @Transactional(readOnly = true)
    public CustomerResponse view(UUID id) {
        return CustomerResponse.from(get(id));
    }

    /** The profile linked to a login; a missing profile (404) is not cached. */
    @Cacheable(cacheNames = CacheConfig.CUSTOMERS_BY_LOGIN, key = "#keycloakUserId")
    @Transactional(readOnly = true)
    public CustomerResponse viewByLogin(String keycloakUserId) {
        return customers.findByKeycloakUserId(keycloakUserId)
                .map(CustomerResponse::from)
                .orElseThrow(() -> new BusinessException(AccountErrorCode.CUSTOMER_NOT_FOUND,
                        "No customer profile is linked to this login yet"));
    }

    /** Changes name and e-mail, then evicts both cached copies of the profile (after the commit). */
    @Transactional
    public CustomerResponse updateContact(UUID id, UpdateContactRequest request) {
        Customer customer = get(id);
        Optional<Customer> emailOwner = customers.findByEmail(request.email().toLowerCase());
        if (emailOwner.isPresent() && !emailOwner.get().getId().equals(id)) {
            throw new BusinessException(AccountErrorCode.CUSTOMER_ALREADY_EXISTS,
                    "Another customer already uses this e-mail");
        }
        customer.updateContact(request.firstName(), request.lastName(), request.email());
        evict(CacheConfig.CUSTOMERS, id);
        if (customer.getKeycloakUserId() != null) {
            evict(CacheConfig.CUSTOMERS_BY_LOGIN, customer.getKeycloakUserId());
        }
        return CustomerResponse.from(customer);
    }

    private void evict(String cacheName, Object key) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.evict(key);
        }
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(AccountErrorCode.CUSTOMER_NOT_FOUND, "Customer " + id + " does not exist",
                Map.of("customerId", id));
    }
}
