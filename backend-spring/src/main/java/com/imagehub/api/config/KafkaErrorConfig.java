package com.imagehub.api.config;

import java.util.Map;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.DelegatingByTypeSerializer;
import org.springframework.kafka.support.serializer.JacksonJsonSerializer;
import org.springframework.util.backoff.FixedBackOff;

import com.imagehub.api.event.ImageEvent;
import com.imagehub.api.event.ThumbnailEvent;

@Configuration
public class KafkaErrorConfig {

    static String deadLetterTopic(String topic) {
        return topic + ".DLT";
    }
    
    /**
     * Configures Kafka error handling and dead-letter message publishing.
     * Failed messages are retried 3 times, then sent to a dead-letter topic.
     * The producer supports both serialized events and unreadable message bytes.
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        // Create a producer that can send both serialized events and unreadable message bytes.
        var json = new JacksonJsonSerializer<Object>();
        json.setAddTypeInfo(false);

        // Use JSON for events and byte arrays for messages that could not be deserialized.
        var serializer = new DelegatingByTypeSerializer(Map.of(
                byte[].class, new ByteArraySerializer(),
                ImageEvent.class, json,
                ThumbnailEvent.class, json));
        var producerFactory = new DefaultKafkaProducerFactory<String, Object>(
                Map.<String, Object>of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers),
                new StringSerializer(), serializer);
        
        // Send failed messages to a DLT for their original topic and partition.
        var recoverer = new DeadLetterPublishingRecoverer(
                new KafkaTemplate<>(producerFactory),
                (message, exception) -> new TopicPartition(deadLetterTopic(message.topic()), message.partition()));

        return new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 3));
    }
}
