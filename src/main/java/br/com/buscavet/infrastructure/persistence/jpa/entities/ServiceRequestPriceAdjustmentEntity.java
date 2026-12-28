package br.com.buscavet.infrastructure.persistence.jpa.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(
        name = "service_request_price_adjustments",
        indexes = {
                @Index(name = "idx_srpa_request_id", columnList = "service_request_id"),
                @Index(name = "idx_srpa_request_status", columnList = "service_request_id, status")
        }
)
public class ServiceRequestPriceAdjustmentEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "service_request_id", nullable = false)
    public Long serviceRequestId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "service_request_id", insertable = false, updatable = false)
    public ServiceRequestEntity serviceRequest;

    @Column(name = "requested_by_vet_account_id", nullable = false)
    public Long requestedByVetAccountId;

    @Column(name = "amount", nullable = false, precision = 10, scale = 2)
    public BigDecimal amount;

    @Column(name = "description", nullable = false, length = 500)
    public String description;

    @Column(name = "justification", nullable = false, length = 600)
    public String justification;

    @Column(name = "status", nullable = false, length = 20)
    public String status;

    @Column(name = "requested_at", nullable = false)
    public Instant requestedAt;

    @Column(name = "responded_at")
    public Instant respondedAt;

    @Column(name = "responded_by_account_id")
    public Long respondedByAccountId;

    @Version
    @Column(name = "version")
    public Long version = 0L;
}
