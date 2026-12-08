package com.digitalbank.account.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A bank customer. Identified internally by a UUID and externally by the national ID (FIN).
 * {@code keycloakUserId} links the customer to their login (the token {@code sub} claim); it is
 * empty for customers served only at a branch.
 */
@Entity
@Table(name = "customers")
public class Customer {

    @Id
    private UUID id;

    @Column(name = "national_id", nullable = false, unique = true, length = 7)
    private String nationalId;

    @Column(name = "first_name", nullable = false)
    private String firstName;

    @Column(name = "last_name", nullable = false)
    private String lastName;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(name = "keycloak_user_id", unique = true, length = 64)
    private String keycloakUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Customer() {
        // for JPA
    }

    public Customer(String nationalId, String firstName, String lastName, String email) {
        this(nationalId, firstName, lastName, email, null);
    }

    public Customer(String nationalId, String firstName, String lastName, String email, String keycloakUserId) {
        this.id = UUID.randomUUID();
        this.nationalId = Objects.requireNonNull(nationalId).toUpperCase();
        this.firstName = Objects.requireNonNull(firstName);
        this.lastName = Objects.requireNonNull(lastName);
        this.email = Objects.requireNonNull(email).toLowerCase();
        this.keycloakUserId = keycloakUserId;
        this.createdAt = Instant.now();
    }

    public void updateContact(String firstName, String lastName, String email) {
        this.firstName = Objects.requireNonNull(firstName);
        this.lastName = Objects.requireNonNull(lastName);
        this.email = Objects.requireNonNull(email).toLowerCase();
    }

    public UUID getId() {
        return id;
    }

    public String getNationalId() {
        return nationalId;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public String getEmail() {
        return email;
    }

    public String getKeycloakUserId() {
        return keycloakUserId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
