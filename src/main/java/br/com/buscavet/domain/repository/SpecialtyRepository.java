package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.Specialty;

import java.util.List;

public interface SpecialtyRepository {
    List<Specialty> listAllSpecialties();

    List<Specialty> findSpecialtiesByIds(List<Long> ids);

    Specialty save(Specialty specialty);
}
