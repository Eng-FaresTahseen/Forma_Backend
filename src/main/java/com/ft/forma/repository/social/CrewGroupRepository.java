package com.ft.forma.repository.social;

import com.ft.forma.entity.social.CrewGroup;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface CrewGroupRepository extends JpaRepository<CrewGroup, UUID> {

    Optional<CrewGroup> findByJoinCode(String joinCode);

    boolean existsByJoinCode(String joinCode);

}
