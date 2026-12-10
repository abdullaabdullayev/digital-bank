package com.digitalbank.notification.messaging;

import com.digitalbank.common.messaging.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

/** The topic this service consumes and its dead-letter topic. */
@Configuration
public class KafkaTopicsConfig {

    @Bean
    KafkaAdmin.NewTopics notificationServiceTopics() {
        return new KafkaAdmin.NewTopics(
                topic(Topics.TRANSFER_LIFECYCLE),
                topic(Topics.TRANSFER_LIFECYCLE + Topics.DLT_SUFFIX));
    }

    private static NewTopic topic(String name) {
        return TopicBuilder.name(name).partitions(Topics.PARTITIONS).replicas(1).build();
    }
}
