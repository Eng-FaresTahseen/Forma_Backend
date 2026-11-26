package com.ft.forma.repository.identity;

import com.ft.forma.entity.identity.Profile;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ProfileRepository extends JpaRepository<Profile, UUID> {

    Optional<Profile> findByUser_Id(UUID userId);

    boolean existsByUser_Id(UUID userId);

}