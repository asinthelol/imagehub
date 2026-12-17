package com.imagehub.api.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {

    @Bean
    NewTopic imageEventsTopic(@Value("${imagehub.kafka.topic}") String name) {
        return topic(name);
    }

    @Bean
    NewTopic thumbnailEventsTopic(@Value("${imagehub.kafka.thumbnail-topic}") String name) {
        return topic(name);
    }

    @Bean
    NewTopic imageEventsDeadLetterTopic(@Value("${imagehub.kafka.topic}") String name) {
        return topic(KafkaErrorConfig.deadLetterTopic(name));
    }

    @Bean
    NewTopic thumbnailEventsDeadLetterTopic(@Value("${imagehub.kafka.thumbnail-topic}") String name) {
        return topic(KafkaErrorConfig.deadLetterTopic(name));
    }

    /**
     * Creates a Kafka {@link NewTopic} configuration with 3 partitions and a replication factor of 1.
     *
     * Uses 1 replica since this is just for local development.
     * @param name the name of the topic to create
     * @return a configured {@link NewTopic} instance
     */
    private static NewTopic topic(String name) {
        return TopicBuilder.name(name).partitions(3).replicas(1).build();
    }
}
