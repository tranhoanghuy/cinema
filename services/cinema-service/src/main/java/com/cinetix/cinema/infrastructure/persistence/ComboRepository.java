package com.cinetix.cinema.infrastructure.persistence;

import com.cinetix.cinema.domain.model.Combo;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ComboRepository extends JpaRepository<Combo, UUID> {
    List<Combo> findByActiveTrueOrderBySortOrderAsc();
}
