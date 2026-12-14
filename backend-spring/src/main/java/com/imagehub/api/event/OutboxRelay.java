package com.imagehub.api.event;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sends outbox rows to Kafka, oldest first, and deletes each row once Kafka has acknowledged it.
 *
 * If the app stops after Kafka acknowledges a send but before the delete commits,
 * that event is sent again on the next run. Both consumers handle repeats (the
 * browser just refetches, and the thumbnail service reuses an existing thumbnail).
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final long SEND_TIMEOUT_SECONDS = 10;

    private final OutboxRepository outbox;
    private final KafkaTemplate<String, ImageEvent> kafka;
    private final String topic;
    private final int batchSize;

    public OutboxRelay(OutboxRepository outbox,
                       KafkaTemplate<String, ImageEvent> kafka,
                       @Value("${imagehub.kafka.topic}") String topic,
                       @Value("${imagehub.outbox.batch-size:100}") int batchSize) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.topic = topic;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${imagehub.outbox.poll-interval-ms:500}")
    @Transactional
    public void relay() {
        List<OutboxEvent> pending = outbox.lockOldest(batchSize);
        for (OutboxEvent row : pending) {
            ImageEvent event = row.toEvent();
            try {
                var md = kafka.send(topic, String.valueOf(event.imageId()), event)
                        .get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        .getRecordMetadata();
                log.info("Published {} to {}-{}@{}", event, md.topic(), md.partition(), md.offset());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                // Stop here rather than skip ahead, so later events for the same image can't
                // overtake this one. The rows already sent are deleted when this method commits.
                log.warn("Could not publish {} (pending for {}), will retry", event,
                        Duration.between(row.getCreatedAt(), Instant.now()), e);
                return;
            }
            outbox.delete(row);
        }
    }
}
