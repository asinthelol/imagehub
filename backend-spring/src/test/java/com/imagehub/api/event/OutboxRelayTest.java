package com.imagehub.api.event;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.zaxxer.hikari.HikariDataSource;

/**
 * Runs the relay on PostgreSQL, so it needs `docker compose up -d`. Kafka is mocked.
 * The relay empties the table it works on, so this uses a schema of its own, never the real outbox.
 */
@DataJpaTest(properties = {
        "spring.datasource.hikari.data-source-properties.currentSchema=outbox_test",
        "spring.datasource.hikari.connection-init-sql=CREATE SCHEMA IF NOT EXISTS outbox_test",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED) // the relay manages its own transactions
class OutboxRelayTest {

    @Autowired OutboxRepository outbox;
    @Autowired TransactionTemplate transaction;
    @Autowired JdbcTemplate jdbc;
    @Autowired HikariDataSource database;

    private final List<Integer> sent = new ArrayList<>();
    private Runnable duringSend = () -> {};
    private int failOn = -1;

    @BeforeEach
    void setUp() {
        assertEquals("outbox_test", jdbc.queryForObject("SELECT current_schema()", String.class));
        outbox.deleteAll();
    }

    @Test
    void sendsEverythingInOrderAndEmptiesTheOutbox() {
        save(1, 2, 3);

        relay().relay();

        assertEquals(List.of(1, 2, 3), sent);
        assertEquals(0, outbox.count());
    }

    @Test
    void holdsNoConnectionWhileWaitingForKafka() {
        save(1);
        List<Integer> inUse = new ArrayList<>();
        duringSend = () -> inUse.add(database.getHikariPoolMXBean().getActiveConnections());

        relay().relay();

        assertEquals(List.of(0), inUse);
    }

    @Test
    void stopsAtAFailureAndCarriesOnFromThereNextTime() {
        save(1, 2, 3);
        failOn = 2;
        relay().relay();
        assertEquals(List.of(1), sent, "3 must not overtake 2");
        assertEquals(2, outbox.count());

        failOn = -1;
        relay().relay();

        assertEquals(List.of(1, 2, 3), sent);
        assertEquals(0, outbox.count());
    }

    @Test
    void aSecondInstanceWaitsItsTurn() {
        save(1, 2);
        OutboxRelay other = relay(1);
        duringSend = () -> {
            duringSend = () -> {};
            save(3);
            other.relay(); // finds 1 and 2 taken, and must not send 3 ahead of them
        };

        relay(2).relay();
        assertEquals(List.of(1, 2), sent);

        other.relay();
        assertEquals(List.of(1, 2, 3), sent);
    }

    @Test
    void eventsTakenByACrashedInstanceAreSentOnceItsClaimExpires() {
        save(1);
        jdbc.update("UPDATE outbox_event SET claimed_until = now() + interval '1 minute'");
        relay().relay();
        assertEquals(List.of(), sent);

        jdbc.update("UPDATE outbox_event SET claimed_until = now() - interval '1 second'");
        relay().relay();
        assertEquals(List.of(1), sent);
    }

    private void save(int... imageIds) {
        for (int id : imageIds) {
            outbox.save(new OutboxEvent(new ImageEvent(ImageEvent.Type.UPLOADED, id, "/uploads/a.png")));
        }
    }

    private OutboxRelay relay() {
        return relay(100);
    }

    private OutboxRelay relay(int batchSize) {
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, ImageEvent> kafka = mock(KafkaTemplate.class);
        when(kafka.send(any(), any(), any())).thenAnswer(call -> {
            duringSend.run();
            ImageEvent event = call.getArgument(2);
            if (event.imageId() == failOn) {
                return CompletableFuture.failedFuture(new IllegalStateException("Kafka is down"));
            }
            sent.add(event.imageId());
            return CompletableFuture.completedFuture(new SendResult<>(
                    null, new RecordMetadata(new TopicPartition("image-events", 0), 0, 0, 0, 0, 0)));
        });
        return new OutboxRelay(outbox, kafka, transaction, "image-events", batchSize);
    }
}
