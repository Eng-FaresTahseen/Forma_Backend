package com.ft.forma.repository.subscription;

import com.ft.forma.entity.subscription.PlanDefinition;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PlanDefinitionRepository extends JpaRepository<PlanDefinition, String> {
    List<PlanDefinition> findAllByOrderByDisplayOrderAscCodeAsc();
}
