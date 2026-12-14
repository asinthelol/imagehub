package com.imagehub.api.event;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records an ImageEvent in the outbox table.
 *  Must be called inside the transaction that changes the image, so the
 * change and its event are saved together.
 */
@Component
public class ImageEventPublisher {

    private final OutboxRepository outbox;

    public ImageEventPublisher(OutboxRepository outbox) {
        this.outbox = outbox;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(ImageEvent event) {
        outbox.save(new OutboxEvent(event));
    }
}
