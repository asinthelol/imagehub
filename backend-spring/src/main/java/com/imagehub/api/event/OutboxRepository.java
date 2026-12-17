package com.imagehub.api.event;

import java.util.List;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface OutboxRepository extends JpaRepository<OutboxEvent, Long> {

    /**
     * Prevents multiple API instances from claiming events at the same time.
     * Returns immediately if another instance already holds the lock.
     * PostgreSQL releases the lock when the transaction ends.
     */
    @Query(value = "SELECT pg_try_advisory_xact_lock(7001)", nativeQuery = true)
    boolean tryLockClaiming();

    List<OutboxEvent> findByOrderById(Limit limit);

    // Make the events available for claiming again.
    @Modifying
    @Query("update OutboxEvent e set e.claimedUntil = null where e.id in :ids")
    void release(List<Long> ids);
}
