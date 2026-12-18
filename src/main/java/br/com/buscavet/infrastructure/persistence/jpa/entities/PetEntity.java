package br.com.buscavet.infrastructure.persistence.jpa.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(
        name = "tutor_pets",
        indexes = {
                @Index(name = "idx_tutor_pets_account_id", columnList = "tutor_account_id")
        }
)
public class PetEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "tutor_account_id", nullable = false)
    public Long tutorAccountId;

    @Column(nullable = false, length = 120)
    public String name;

    @Column(nullable = false, length = 30)
    public String species;

    @Column(length = 120)
    public String breed;

    @Column(length = 20)
    public String sex;

    @Column(name = "birth_date")
    public LocalDate birthDate;

    @Column(name = "approximate_age", length = 60)
    public String approximateAge;

    @Column(name = "pet_size", length = 20)
    public String size;

    @Column(name = "photo_url", columnDefinition = "TEXT")
    public String photoUrl;

    @Column(length = 600)
    public String notes;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt;
}
