package com.imagehub.api.event;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * An ImageEvent waiting to be sent to Kafka. It is written in the same transaction as the image
 * change it describes, so the two either both happen or neither does. OutboxRelay sends rows in id
 * order and deletes each one once Kafka has acknowledged it.
 */
@Entity
@Table(name = "outbox_event")
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ImageEvent.Type type;

    @Column(nullable = false)
    private Integer imageId;

    private String path;

    @Column(nullable = false)
    private Instant createdAt;

    // Prevent another API instance from sending this event until the claim expires.
    private Instant claimedUntil;

    protected OutboxEvent() {} // required by JPA

    OutboxEvent(ImageEvent event) {
        this.type = event.type();
        this.imageId = event.imageId();
        this.path = event.path();
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public Instant getCreatedAt() { return createdAt; }

    boolean isClaimed(Instant now) {
        return claimedUntil != null && claimedUntil.isAfter(now);
    }

    // Mark the event as claimed until the given time.
    void claim(Instant until) {
        claimedUntil = until;
    }

    // Convert the stored event back into an event for publishing.
    public ImageEvent toEvent() {
        return new ImageEvent(type, imageId, path);
    }
}
