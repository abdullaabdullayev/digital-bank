package com.digitalbank.account.dto;

import com.digitalbank.account.model.Customer;

import java.time.Instant;
import java.util.UUID;

public record CustomerResponse(UUID id, String nationalId, String firstName, String lastName,
                               String email, boolean onlineAccess, Instant createdAt) {

    public static CustomerResponse from(Customer c) {
        return new CustomerResponse(c.getId(), c.getNationalId(), c.getFirstName(), c.getLastName(),
                c.getEmail(), c.getKeycloakUserId() != null, c.getCreatedAt());
    }
}
