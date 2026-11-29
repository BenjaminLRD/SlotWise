package com.slotwise.resource;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * "This organization member manages this resource." Separate from the organization role: the role says what
 * kind of person someone is, the assignment says which resources they may manage. The database guarantees
 * (composite foreign keys) that the resource and the member belong to {@code organizationId}.
 */
@Entity
@Table(name = "resource_manager_assignments")
public class ManagerAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "resource_id", nullable = false, updatable = false)
    private UUID resourceId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "assigned_by", updatable = false)
    private UUID assignedBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ManagerAssignment() {
    }

    public ManagerAssignment(UUID organizationId, UUID resourceId, UUID userId, UUID assignedBy) {
        this.organizationId = organizationId;
        this.resourceId = resourceId;
        this.userId = userId;
        this.assignedBy = assignedBy;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public UUID getResourceId() {
        return resourceId;
    }

    public UUID getUserId() {
        return userId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
