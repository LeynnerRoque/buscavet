package br.com.buscavet.infrastructure.persistence.jpa.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

@Entity
@Table(
        name = "service_reviews",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_review_request_reviewer", columnNames = {"request_id", "reviewer_account_id"})
        },
        indexes = {
                @Index(name = "idx_sr_target_role", columnList = "target_account_id, target_role"),
                @Index(name = "idx_sr_request_id", columnList = "request_id")
        }
)
public class ServiceReviewEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "request_id", nullable = false)
    public Long requestId;

    @Column(name = "reviewer_account_id", nullable = false)
    public Long reviewerAccountId;

    @Column(name = "reviewer_role", nullable = false, length = 30)
    public String reviewerRole;

    @Column(name = "reviewer_name", nullable = false, length = 160)
    public String reviewerName;

    @Column(name = "target_account_id", nullable = false)
    public Long targetAccountId;

    @Column(name = "target_role", nullable = false, length = 30)
    public String targetRole;

    @Column(name = "overall_rating", nullable = false)
    public int overallRating;

    @Column(name = "criteria_json", length = 1000)
    public String criteriaJson;

    @Column(name = "comment", length = 800)
    public String comment;

    @Column(name = "moderation_status", nullable = false, length = 30)
    public String moderationStatus;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt;
}
