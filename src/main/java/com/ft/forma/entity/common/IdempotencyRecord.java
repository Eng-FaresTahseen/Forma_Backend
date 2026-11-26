package com.ft.forma.entity.common;

import com.ft.forma.entity.identity.User;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * The stored answer of a request that carried an Idempotency-Key.
 * The app replays queued changes after being offline; a repeated key returns
 * the ORIGINAL response and creates nothing a second time.
 */
@Entity
@Table(
        name = "idempotency_records",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_idempotency_user_key",
                columnNames = {"user_id", "idem_key"}
        )
)
public class IdempotencyRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "idem_key", nullable = false, length = 128)
    private String idemKey;

    /** e.g. "POST /workout/logs": a key reused on a different endpoint is a client bug. */
    @Column(nullable = false, length = 100)
    private String endpoint;

    @Column(columnDefinition = "TEXT")
    private String responseBody;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    protected IdempotencyRecord() {}

    public IdempotencyRecord(User user, String key, String endpoint, String responseBody) {
        this.user = user;
        this.idemKey = key;
        this.endpoint = endpoint;
        this.responseBody = responseBody;
    }

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now();
    }

    public String getEndpoint() { return endpoint; }
    public String getResponseBody() { return responseBody; }
}
