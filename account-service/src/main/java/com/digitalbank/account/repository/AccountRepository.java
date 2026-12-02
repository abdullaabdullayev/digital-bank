package com.digitalbank.account.repository;

import com.digitalbank.account.model.Account;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    Optional<Account> findByNumber(String number);

    /**
     * Internal accounts (such as the cash account) take part in every deposit and withdrawal, so
     * optimistic locking alone would make unrelated requests fail with conflicts. They are locked
     * pessimistically instead: concurrent postings simply wait their turn.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.number = :number and a.type = com.digitalbank.account.model.AccountType.INTERNAL")
    Optional<Account> lockInternalAccount(String number);

    List<Account> findAllByCustomerIdOrderByOpenedAt(UUID customerId);

    boolean existsByIdAndCustomerKeycloakUserId(UUID id, String keycloakUserId);

    @Query(value = "select nextval('account_number_seq')", nativeQuery = true)
    long nextAccountSequence();
}
