package com.ft.forma.entity.social;

import com.ft.forma.entity.identity.User;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** A "Gym Crew". Members join with the secret joinCode, never with a publicId. */
@Entity
@Table(name = "groups")
public class CrewGroup {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 60)
    private String name;

    @Column(nullable = false, unique = true, length = 16)
    private String joinCode;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    protected CrewGroup() {}

    public CrewGroup(String name, String joinCode, User owner) {
        this.name = name;
        this.joinCode = joinCode;
        this.owner = owner;
    }

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now();
    }

    public void setOwner(User owner) { this.owner = owner; }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getJoinCode() { return joinCode; }
    public User getOwner() { return owner; }
    public Instant getCreatedAt() { return createdAt; }
}
