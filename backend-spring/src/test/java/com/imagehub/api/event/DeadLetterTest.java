package com.imagehub.api.event;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.imagehub.api.config.KafkaErrorConfig;
import com.imagehub.api.config.KafkaTopicConfig;
import com.imagehub.api.image.Image;
import com.imagehub.api.image.ImageService;

/**
 * Tests that failed Kafka messages are sent to a dead-letter topic without blocking later messages.
 * Uses an in-memory Kafka broker and mocks the database and WebSocket dependencies.
 */
@SpringBootTest(webEnvironment = WebEnvironment.NONE,
        properties = "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        classes = {KafkaErrorConfig.class, KafkaTopicConfig.class, ImageEventConsumer.class, ThumbnailEventConsumer.class})
@ImportAutoConfiguration(KafkaAutoConfiguration.class)
@EmbeddedKafka(partitions = 3)
class DeadLetterTest {

    private static final String THUMB = "/uploads/thumbs/a.webp";

    @Autowired EmbeddedKafkaBroker broker;
    @MockitoBean ImageService images;
    @MockitoBean SimpMessagingTemplate websocket;

    @BeforeEach
    void setUp() {
        when(images.attachThumbnail(anyInt(), any())).thenReturn(Optional.of(new Image("a", "/uploads/a.png")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{this is not json", "{\"type\":\"RENAMED\",\"imageId\":1}"})
    void aMalformedImageEventIsSetAside(String bad) throws Exception {
        send("image-events", bad);
        send("image-events", "{\"type\":\"UPLOADED\",\"imageId\":2}");

        verify(websocket, timeout(20_000)).convertAndSend(
                "/topic/images", new ImageEvent(ImageEvent.Type.UPLOADED, 2, null));
        var dead = awaitDeadLetter("image-events.DLT", bad);
        assertEquals("imagehub-websocket", header(dead, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP));
    }

    @Test
    void aMalformedThumbnailEventIsSetAside() throws Exception {
        send("thumbnail-events", "{broken");
        send("thumbnail-events", thumbnail(3));

        verify(images, timeout(20_000)).attachThumbnail(3, THUMB);
        awaitDeadLetter("thumbnail-events.DLT", "{broken");
    }

    @Test
    void aThumbnailThatCannotBeSavedIsRetriedThenSetAsideWhole() throws Exception {
        when(images.attachThumbnail(eq(4), any())).thenThrow(new IllegalStateException("database down"));

        send("thumbnail-events", thumbnail(4));
        send("thumbnail-events", thumbnail(5));

        verify(images, timeout(20_000)).attachThumbnail(5, THUMB);
        verify(images, times(4)).attachThumbnail(4, THUMB); // initial attempt plus 3 retries
        awaitDeadLetter("thumbnail-events.DLT", thumbnail(4)); // original message is preserved
    }

    @Test
    void aShortOutageLosesNothing() throws Exception {
        when(images.attachThumbnail(eq(6), any()))
                .thenThrow(new IllegalStateException("database down"))
                .thenReturn(Optional.of(new Image("b", "/uploads/b.png")));

        send("thumbnail-events", thumbnail(6));

        verify(websocket, timeout(20_000)).convertAndSend(eq("/topic/images"), any(ThumbnailEventConsumer.Refresh.class));
    }

    private static String thumbnail(int id) {
        return "{\"imageId\":" + id + ",\"thumbPath\":\"" + THUMB + "\"}";
    }

    // Always use the same key so messages go to the same partition and keep their order.
    private void send(String topic, String json) throws Exception {
        var producers = new DefaultKafkaProducerFactory<>(
                KafkaTestUtils.producerProps(broker), new StringSerializer(), new StringSerializer());
        try (var producer = producers.createProducer()) {
            producer.send(new ProducerRecord<>(topic, "key", json)).get(10, TimeUnit.SECONDS);
        } finally {
            producers.destroy();
        }
    }
    
    // Read from the dead-letter topic until the expected message arrives or the timeout expires.
    private ConsumerRecord<String, String> awaitDeadLetter(String topic, String value) {
        Map<String, Object> properties = KafkaTestUtils.consumerProps(broker, "reader-" + System.nanoTime(), false);
        properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (var consumer = new KafkaConsumer<>(
                properties, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (System.nanoTime() < deadline) {
                for (var message : consumer.poll(Duration.ofMillis(300))) {
                    if (value.equals(message.value())) {
                        return message;
                    }
                }
            }
        }
        throw new AssertionError(value + " did not arrive on " + topic);
    }

    // Find the original consumer group stored in the dead-letter message headers.
    private static String header(ConsumerRecord<?, ?> message, String name) {
        return new String(message.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
    }
}
