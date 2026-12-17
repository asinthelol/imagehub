package com.imagehub.api.event;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends outbox rows to Kafka, oldest first, and deletes each row once Kafka has acknowledged it.
 *
 * Events are claimed in a short transaction, sent outside a transaction, and then deleted
 * in another transaction. Only one API instance can send events at a time.
 *
 * If the app stops after Kafka receives an event but before it is deleted, the event
 * may be sent again after the claim expires. Consumers must handle duplicate events.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private static final Duration CLAIM = Duration.ofSeconds(60);
    private static final Duration SENDING = Duration.ofSeconds(10);
    private static final Duration SEND_TIMEOUT = Duration.ofSeconds(10);

    private final OutboxRepository outbox;
    private final KafkaTemplate<String, ImageEvent> kafka;
    private final TransactionTemplate transaction;
    private final String topic;
    private final int batchSize;

    public OutboxRelay(OutboxRepository outbox,
                       KafkaTemplate<String, ImageEvent> kafka,
                       TransactionTemplate transaction,
                       @Value("${imagehub.kafka.topic}") String topic,
                       @Value("${imagehub.outbox.batch-size:100}") int batchSize) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.transaction = transaction;
        this.topic = topic;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${imagehub.outbox.poll-interval-ms:500}")
    public void relay() {
        // Claim events in a short transaction so Kafka delays don't hold database locks.
        List<OutboxEvent> claimed = transaction.execute(status -> claimOldest());
        if (claimed.isEmpty()) {
            return;
        }

        int sent = 0;
        boolean interrupted = false;
        long stopAt = System.nanoTime() + SENDING.toNanos();
        try {
            // Stop at the first failure to preserve event order.
            while (sent < claimed.size() && System.nanoTime() < stopAt && send(claimed.get(sent))) {
                sent++;
            }
        } catch (InterruptedException e) {
            interrupted = true; // Stop sending because the thread was interrupted.
        }

        List<Long> ids = claimed.stream().map(OutboxEvent::getId).toList();
        List<Long> done = ids.subList(0, sent);
        List<Long> notSent = ids.subList(sent, ids.size());

        // Delete successfully sent events and release the rest for another attempt.
        transaction.executeWithoutResult(status -> {
            outbox.deleteAllByIdInBatch(done);
            outbox.release(notSent);
        });
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    // Claim the oldest events before sending them.
    private List<OutboxEvent> claimOldest() {
        if (!outbox.tryLockClaiming()) {
            return List.of();
        }
        Instant now = Instant.now();
        List<OutboxEvent> oldest = outbox.findByOrderById(Limit.of(batchSize));
        // Skip this batch if an earlier event is still claimed.
        if (oldest.stream().anyMatch(row -> row.isClaimed(now))) {
            return List.of();
        }
        oldest.forEach(row -> row.claim(now.plus(CLAIM))); // saved when the transaction commits
        return oldest;
    }

    private boolean send(OutboxEvent row) throws InterruptedException {
        ImageEvent event = row.toEvent();
        try {
            var md = kafka.send(topic, String.valueOf(event.imageId()), event)
                    .get(SEND_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
                    .getRecordMetadata();
            log.info("Published {} to {}-{}@{}", event, md.topic(), md.partition(), md.offset());
            return true;
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Could not publish {} (pending for {}), will retry", event,
                    Duration.between(row.getCreatedAt(), Instant.now()), e);
            return false;
        }
    }
}
