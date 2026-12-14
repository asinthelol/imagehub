package com.imagehub.api.event;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OutboxRepository extends JpaRepository<OutboxEvent, Long> {

    /**
     * The oldest pending events, locked until the calling transaction ends. SKIP LOCKED lets a
     * second API instance take the next rows instead of waiting or sending the same ones.
     */
    @Query(value = "SELECT * FROM outbox_event ORDER BY id LIMIT :limit FOR UPDATE SKIP LOCKED",
           nativeQuery = true)
    List<OutboxEvent> lockOldest(int limit);
}
