package com.digitalbank.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.beans.factory.ObjectProvider;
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
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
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
    OutboxTracing outboxTracing(ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        return new OutboxTracing(tracer, propagator);
    }

    @Bean
    @ConditionalOnMissingBean
    OutboxWriter outboxWriter(JdbcTemplate jdbc, ObjectMapper objectMapper, OutboxTracing tracing) {
        return new OutboxWriter(jdbc, objectMapper, tracing);
    }

    @Bean
    @ConditionalOnMissingBean
    OutboxRelay outboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka, TransactionTemplate transaction,
                            OutboxTracing tracing, @Value("${bank.outbox.batch-size:100}") int batchSize) {
        return new OutboxRelay(jdbc, kafka, transaction, tracing, batchSize);
    }

    @Bean
    @ConditionalOnMissingBean
    ProcessedMessages processedMessages(JdbcTemplate jdbc) {
        return new ProcessedMessages(jdbc);
    }

    /**
     * Failed records are retried with exponential backoff (0.5s, 1s, 2s, 4s), then published to
     * {@code <topic>-dlt} so one poison message cannot block its partition. Malformed JSON is not
     * retried: it would fail the same way every time. Every dead letter is counted in
     * {@code bank.kafka.dead.letters} (tag {@code topic}), so an alert can fire on it.
     */
    @Bean
    @ConditionalOnMissingBean(CommonErrorHandler.class)
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka, ObjectProvider<MeterRegistry> meters) {
        ExponentialBackOff backOff = new ExponentialBackOff(500, 2.0);
        backOff.setMaxElapsedTime(8_000);
        DeadLetterPublishingRecoverer deadLetters = new DeadLetterPublishingRecoverer(kafka);
        ConsumerRecordRecoverer countingRecoverer = (record, ex) -> {
            meters.ifAvailable(registry -> registry.counter("bank.kafka.dead.letters", "topic", record.topic())
                    .increment());
            deadLetters.accept(record, ex);
        };
        DefaultErrorHandler handler = new DefaultErrorHandler(countingRecoverer, backOff);
        handler.addNotRetryableExceptions(JsonProcessingException.class);
        return handler;
    }

    /**
     * {@code bank.outbox.pending}: messages written but not yet published. A growing value means
     * Kafka is unreachable or the relay is stuck. Read on each scrape (cheap: partial index).
     */
    @Bean
    @ConditionalOnClass(name = "io.micrometer.core.instrument.MeterRegistry")
    MeterBinder outboxMetrics(JdbcTemplate jdbc) {
        return registry -> Gauge.builder("bank.outbox.pending", jdbc, j -> {
                    Long pending = j.queryForObject(
                            "select count(*) from outbox_messages where published_at is null", Long.class);
                    return pending == null ? 0 : pending;
                })
                .description("Outbox messages not yet published to Kafka")
                .register(registry);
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
