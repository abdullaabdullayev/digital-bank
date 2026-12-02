package com.digitalbank.account.repository;

import com.digitalbank.account.model.Customer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface CustomerRepository extends JpaRepository<Customer, UUID> {

    boolean existsByNationalIdOrEmail(String nationalId, String email);
}
