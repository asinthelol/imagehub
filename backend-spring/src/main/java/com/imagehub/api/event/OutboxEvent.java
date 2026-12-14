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

    protected OutboxEvent() {} // required by JPA

    OutboxEvent(ImageEvent event) {
        this.type = event.type();
        this.imageId = event.imageId();
        this.path = event.path();
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public Instant getCreatedAt() { return createdAt; }

    public ImageEvent toEvent() {
        return new ImageEvent(type, imageId, path);
    }
}
