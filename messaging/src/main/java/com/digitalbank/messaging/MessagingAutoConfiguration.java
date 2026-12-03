package com.digitalbank.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.redis.spring.RedisLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * Registers the outbox, the idempotency store and the Kafka error handler in every service that
 * has both a database and Kafka. Each service creates the {@code outbox_messages} and
 * {@code processed_messages} tables in its own Flyway migrations.
 * <p>
 * When the service also has Redis, the outbox relay runs under a ShedLock distributed lock, so
 * only one instance polls at a time.
 */
@AutoConfiguration(after = {JdbcTemplateAutoConfiguration.class, KafkaAutoConfiguration.class,
        TransactionAutoConfiguration.class, RedisAutoConfiguration.class})
@ConditionalOnBean({JdbcTemplate.class, KafkaTemplate.class})
@EnableScheduling
public class MessagingAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    OutboxWriter outboxWriter(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        return new OutboxWriter(jdbc, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    OutboxRelay outboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka, TransactionTemplate transaction,
                            @Value("${bank.outbox.batch-size:100}") int batchSize) {
        return new OutboxRelay(jdbc, kafka, transaction, batchSize);
    }

    @Bean
    @ConditionalOnMissingBean
    ProcessedMessages processedMessages(JdbcTemplate jdbc) {
        return new ProcessedMessages(jdbc);
    }

    /**
     * Failed records are retried with exponential backoff (0.5s, 1s, 2s, 4s), then published to
     * {@code <topic>-dlt} so one poison message cannot block its partition. Malformed JSON is not
     * retried: it would fail the same way every time.
     */
    @Bean
    @ConditionalOnMissingBean(CommonErrorHandler.class)
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka) {
        ExponentialBackOff backOff = new ExponentialBackOff(500, 2.0);
        backOff.setMaxElapsedTime(8_000);
        DefaultErrorHandler handler = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafka), backOff);
        handler.addNotRetryableExceptions(JsonProcessingException.class);
        return handler;
    }

    /**
     * Distributed lock for scheduled tasks, stored in Redis under
     * {@code job-lock:<application name>:<task>}. Fails open: see {@link FailOpenLockProvider}.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.data.redis.connection.RedisConnectionFactory")
    @ConditionalOnBean(type = "org.springframework.data.redis.connection.RedisConnectionFactory")
    @EnableSchedulerLock(defaultLockAtMostFor = "PT30S")
    static class SchedulerLockConfiguration {

        @Bean
        @ConditionalOnMissingBean
        LockProvider lockProvider(RedisConnectionFactory connectionFactory,
                                  @Value("${spring.application.name:application}") String applicationName) {
            return new FailOpenLockProvider(new RedisLockProvider(connectionFactory, applicationName));
        }
    }
}
