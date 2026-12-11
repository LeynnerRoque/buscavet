package br.com.buscavet.infrastructure.persistence.jpa.entities;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "vets", uniqueConstraints = {
        @UniqueConstraint(name = "uk_vet_crmv", columnNames = "crmv"),
        @UniqueConstraint(name = "uk_vet_email", columnNames = "email")
})
public class VetJpaEntity extends PanacheEntityBase {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(nullable = false, length = 80)
    public String crmv;

    @Column(nullable = false, length = 160)
    public String nome;

    @Column(nullable = false, length = 160)
    public String email;

    @Column(nullable = false, length = 120)
    public String cidade;

    @Column(nullable = false)
    public double latitude;

    @Column(nullable = false)
    public double longitude;

    @Column(length = 50)
    public String telefone;

    @Column(name = "owner_account_id")
    public Long ownerAccountId;

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
            name = "vet_specialties",
            joinColumns = @JoinColumn(name = "vet_id"),
            inverseJoinColumns = @JoinColumn(name = "specialty_id"))
    public List<SpecialtyJpaEntity> especialidades = new ArrayList<>();

    public VetJpaEntity() {
    }
}
