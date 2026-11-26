package com.ft.forma.repository.social;

import com.ft.forma.entity.social.PointEvent;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PointEventRepository extends JpaRepository<PointEvent, UUID> {

    /** Rows are {userId (UUID), points (Long)}. */
    @Query("""
            select p.user.id, sum(p.points) from PointEvent p
            where p.user.id in :userIds and p.createdAt >= :since
            group by p.user.id
            """)
    List<Object[]> totals(@Param("userIds") Collection<UUID> userIds,
                          @Param("since") Instant since);

    long countByUser_IdInAndCreatedAtGreaterThanEqual(Collection<UUID> userIds, Instant since);

}
