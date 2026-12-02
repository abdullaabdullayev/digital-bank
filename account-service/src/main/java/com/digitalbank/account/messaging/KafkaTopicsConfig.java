package com.digitalbank.account.messaging;

import com.digitalbank.common.messaging.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * Topics this service consumes (with their dead-letter topic) and produces. KafkaAdmin creates
 * missing ones at startup; declaring the same topic in several services is harmless.
 */
@Configuration
public class KafkaTopicsConfig {

    @Bean
    KafkaAdmin.NewTopics accountServiceTopics() {
        return new KafkaAdmin.NewTopics(
                topic(Topics.TRANSFER_COMMANDS),
                topic(Topics.TRANSFER_COMMANDS + Topics.DLT_SUFFIX),
                topic(Topics.TRANSFER_EVENTS));
    }

    private static NewTopic topic(String name) {
        return TopicBuilder.name(name).partitions(Topics.PARTITIONS).replicas(1).build();
    }
}
