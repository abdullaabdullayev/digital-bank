package com.digitalbank.account.model;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * One business operation recorded in the ledger (journal header).
 * <p>
 * A posting owns at least two {@link LedgerEntry entries}; their debits and credits always sum to
 * the same amount, so money is never created or destroyed. Postings and entries are append-only:
 * a mistake is corrected with a new, reversing posting, never by editing history.
 */
@Entity
@Table(name = "postings")
public class Posting {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private PostingType type;

    @Column(length = 140)
    private String description;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "posting", cascade = CascadeType.PERSIST)
    private List<LedgerEntry> entries = new ArrayList<>();

    protected Posting() {
        // for JPA
    }

    public Posting(PostingType type, String description) {
        this.id = UUID.randomUUID();
        this.type = type;
        this.description = description;
        this.createdAt = Instant.now();
    }

    void addEntry(LedgerEntry entry) {
        entries.add(entry);
    }

    public UUID getId() {
        return id;
    }

    public PostingType getType() {
        return type;
    }

    public String getDescription() {
        return description;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public List<LedgerEntry> getEntries() {
        return Collections.unmodifiableList(entries);
    }
}
