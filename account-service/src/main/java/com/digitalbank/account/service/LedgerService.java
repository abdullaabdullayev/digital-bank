package com.digitalbank.account.service;

import com.digitalbank.account.model.Account;
import com.digitalbank.account.model.EntryDirection;
import com.digitalbank.account.model.LedgerEntry;
import com.digitalbank.account.model.Posting;
import com.digitalbank.account.model.PostingType;
import com.digitalbank.account.repository.AccountRepository;
import com.digitalbank.common.money.Money;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;

/**
 * The only place where account balances change.
 * <p>
 * Every operation is a balanced {@link Posting}: one account is debited and another is credited
 * with the same amount, in the same database transaction. Because of that the sum of all balances
 * in a currency is always zero, which is checked in the integration tests.
 */
@Service
public class LedgerService {

    private final EntityManager entityManager;
    private final AccountRepository accounts;

    public LedgerService(EntityManager entityManager, AccountRepository accounts) {
        this.entityManager = entityManager;
        this.accounts = accounts;
    }

    /** Moves {@code amount} from {@code debit} to {@code credit}. Must run inside the caller's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Posting transfer(PostingType type, String description, Account debit, Account credit, Money amount) {
        if (debit.getId().equals(credit.getId())) {
            throw new IllegalArgumentException("Debit and credit accounts must differ");
        }
        Posting posting = new Posting(type, description);
        LedgerEntry.apply(posting, debit, EntryDirection.DEBIT, amount);
        LedgerEntry.apply(posting, credit, EntryDirection.CREDIT, amount);
        entityManager.persist(posting);
        // flush now so an optimistic-lock conflict surfaces here, inside the request, as a 409
        accounts.flush();
        return posting;
    }
}
