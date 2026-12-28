package br.com.buscavet.infrastructure.persistence.jpa.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "vet_profiles")
public class VetProfileEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "account_id", nullable = false, unique = true)
    public Long accountId;

    @Column(nullable = false, length = 160)
    public String nome;

    @Column(nullable = false, length = 80)
    public String crmv;

    @Column(nullable = false, length = 180)
    public String email;

    @Column(length = 50)
    public String telefone;

    @Column(nullable = false, length = 120)
    public String cidade;

    @Column(name = "photo_url", columnDefinition = "TEXT")
    public String photoUrl;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "especialidades_json")
    public String especialidadesJson;

    @Column(name = "accepts_insurance", nullable = false)
    public boolean acceptsInsurance;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "insurances_json")
    public String insurancesJson;

    @Column(name = "home_service", nullable = false)
    public boolean homeService;

    @Column(name = "clinic_price", precision = 10, scale = 2)
    public BigDecimal clinicPrice;

    @Column(name = "home_visit_price", precision = 10, scale = 2)
    public BigDecimal homeVisitPrice;

    @Column(name = "open_24_hours", nullable = false)
    public boolean open24Hours;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "weekly_schedule_json")
    public String weeklyScheduleJson;

    @Column(nullable = false)
    public double latitude;

    @Column(nullable = false)
    public double longitude;

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt;
}