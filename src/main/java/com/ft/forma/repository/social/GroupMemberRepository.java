package com.ft.forma.repository.social;

import com.ft.forma.entity.social.GroupMember;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GroupMemberRepository extends JpaRepository<GroupMember, UUID> {

    List<GroupMember> findAllByUser_Id(UUID userId);

    List<GroupMember> findAllByGroup_IdOrderByJoinedAtAsc(UUID groupId);

    Optional<GroupMember> findByGroup_IdAndUser_Id(UUID groupId, UUID userId);

    long countByGroup_Id(UUID groupId);

}
