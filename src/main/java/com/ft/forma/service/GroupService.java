package com.ft.forma.service;

import com.ft.forma.dto.GroupDtos.*;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.social.CrewGroup;
import com.ft.forma.entity.social.GroupMember;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.social.CrewGroupRepository;
import com.ft.forma.repository.social.GroupMemberRepository;
import com.ft.forma.repository.social.PointEventRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * "Gym Crew". Members join with a random secret joinCode (never the publicId).
 * Points come from point_events, written when a workout log is saved.
 */
@Service
public class GroupService {

    /** No 0/O, 1/I/L: easy to read out loud. */
    private static final String CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 8;

    private final CrewGroupRepository groupRepository;
    private final GroupMemberRepository memberRepository;
    private final PointEventRepository pointRepository;
    private final UserRepository userRepository;
    private final SecureRandom random = new SecureRandom();

    public GroupService(
            CrewGroupRepository groupRepository,
            GroupMemberRepository memberRepository,
            PointEventRepository pointRepository,
            UserRepository userRepository
    ) {
        this.groupRepository = groupRepository;
        this.memberRepository = memberRepository;
        this.pointRepository = pointRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<CrewDto> mine(UUID userId) {
        List<CrewDto> out = new ArrayList<>();
        for (GroupMember m : memberRepository.findAllByUser_Id(userId)) {
            out.add(toDto(m.getGroup(), userId));
        }
        return out;
    }

    @Transactional
    public CrewDto create(UUID userId, String name) {
        User user = user(userId);
        CrewGroup group = groupRepository.save(new CrewGroup(name.trim(), newJoinCode(), user));
        memberRepository.save(new GroupMember(group, user));
        return toDto(group, userId);
    }

    @Transactional
    public CrewDto join(UUID userId, String rawCode) {
        String code = rawCode.trim().toUpperCase(Locale.ROOT);
        CrewGroup group = groupRepository.findByJoinCode(code)
                .orElseThrow(() -> notFound("No crew found with that code."));

        if (memberRepository.findByGroup_IdAndUser_Id(group.getId(), userId).isEmpty()) {
            memberRepository.save(new GroupMember(group, user(userId)));
        }
        return toDto(group, userId);
    }

    @Transactional
    public void leave(UUID userId, UUID groupId) {
        GroupMember me = memberRepository.findByGroup_IdAndUser_Id(groupId, userId)
                .orElseThrow(() -> notFound("Crew not found."));
        CrewGroup group = me.getGroup();

        memberRepository.delete(me);
        memberRepository.flush();

        List<GroupMember> remaining = memberRepository.findAllByGroup_IdOrderByJoinedAtAsc(groupId);
        if (remaining.isEmpty()) {
            groupRepository.delete(group);
        } else if (group.getOwner().getId().equals(userId)) {
            group.setOwner(remaining.get(0).getUser()); // longest-standing member takes over
        }
    }

    @Transactional(readOnly = true)
    public LeaderboardDto leaderboard(UUID userId, UUID groupId, String range) {
        // Not a member: 404, so nobody can probe which crews exist.
        memberRepository.findByGroup_IdAndUser_Id(groupId, userId)
                .orElseThrow(() -> notFound("Crew not found."));

        List<GroupMember> members = memberRepository.findAllByGroup_IdOrderByJoinedAtAsc(groupId);
        List<UUID> ids = new ArrayList<>();
        for (GroupMember m : members) ids.add(m.getUser().getId());

        Instant now = Instant.now();
        Instant since = switch (range == null ? "week" : range) {
            case "month" -> now.minus(Duration.ofDays(30));
            case "all" -> Instant.EPOCH;
            default -> now.minus(Duration.ofDays(7));
        };

        Map<UUID, Integer> points = new HashMap<>();
        for (Object[] row : pointRepository.totals(ids, since)) {
            points.put((UUID) row[0], ((Number) row[1]).intValue());
        }

        record Row(UUID id, String name, int points) {}
        List<Row> rows = new ArrayList<>();
        for (GroupMember m : members) {
            UUID id = m.getUser().getId();
            rows.add(new Row(id, m.getUser().getName(), points.getOrDefault(id, 0)));
        }
        rows.sort(Comparator.comparingInt(Row::points).reversed().thenComparing(Row::name));

        List<EntryDto> entries = new ArrayList<>();
        int rank = 0;
        int previousPoints = Integer.MIN_VALUE;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (row.points() != previousPoints) rank = i + 1; // equal points share a rank
            previousPoints = row.points();
            entries.add(new EntryDto(rank, row.id().toString(), row.name(), row.points(), row.id().equals(userId)));
        }

        // Weekly crew goal: three workouts per member.
        long done = pointRepository.countByUser_IdInAndCreatedAtGreaterThanEqual(
                ids, now.minus(Duration.ofDays(7)));
        ChallengeDto challenge = new ChallengeDto(
                "Crew workouts this week", (int) done, Math.max(3, ids.size() * 3));

        return new LeaderboardDto(entries, challenge);
    }

    /** Looks a person up by their public ID (shown on their profile) and says if they're already in this crew. */
    @Transactional(readOnly = true)
    public UserSearchDto searchUser(UUID requesterId, UUID groupId, String publicId) {
        // Not a member: 404, same as leaderboard() — nobody can probe which crews exist.
        memberRepository.findByGroup_IdAndUser_Id(groupId, requesterId)
                .orElseThrow(() -> notFound("Crew not found."));

        User found = userRepository.findByPublicId(publicId.trim())
                .orElseThrow(() -> notFound("No user found with that ID."));

        boolean isMember = memberRepository.findByGroup_IdAndUser_Id(groupId, found.getId()).isPresent();

        return new UserSearchDto(found.getId().toString(), found.getPublicId(), found.getName(), isMember);
    }

    // ---- helpers -----------------------------------------------------------

    private CrewDto toDto(CrewGroup g, UUID viewer) {
        return new CrewDto(
                g.getId().toString(),
                g.getName(),
                g.getJoinCode(),
                (int) memberRepository.countByGroup_Id(g.getId()),
                g.getOwner().getId().equals(viewer)
        );
    }

    private String newJoinCode() {
        String code;
        do {
            StringBuilder sb = new StringBuilder(CODE_LENGTH);
            for (int i = 0; i < CODE_LENGTH; i++) {
                sb.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
            }
            code = sb.toString();
        } while (groupRepository.existsByJoinCode(code));
        return code;
    }

    private User user(UUID userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Please log in again."));
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
