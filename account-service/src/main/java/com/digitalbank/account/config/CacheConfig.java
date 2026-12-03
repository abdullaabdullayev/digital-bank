package com.digitalbank.account.config;

import com.digitalbank.account.dto.CustomerResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.LoggingCacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;

import java.time.Duration;
import java.util.Set;

/**
 * Redis cache for customer profiles, which are read on every page load and rarely change.
 * <p>
 * What is deliberately <em>not</em> cached: balances and ledger entries. A bank must never show a
 * stale balance, and the ledger query is already a single indexed lookup.
 * <ul>
 *   <li>Values are stored as plain JSON of the response DTO (never JPA entities, never Java
 *       serialization), under versioned keys {@code account-service:v1:<cache>::<key>}; changing
 *       the DTO shape means bumping the version instead of reading incompatible old entries.</li>
 *   <li>The cache manager is transaction-aware: evictions run after the database commit, so a
 *       concurrent reader cannot put the old value back in between.</li>
 *   <li>Cache errors are logged and treated as a miss: if Redis is down, reads go to the database.</li>
 * </ul>
 */
@Configuration
@EnableCaching
public class CacheConfig implements CachingConfigurer {

    public static final String CUSTOMERS = "customers";
    public static final String CUSTOMERS_BY_LOGIN = "customers-by-login";
    static final String KEY_VERSION = "v1";

    @Bean
    RedisCacheManager cacheManager(RedisConnectionFactory connectionFactory, ObjectMapper objectMapper) {
        RedisCacheConfiguration customerProfiles = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(10))
                .disableCachingNullValues()
                .computePrefixWith(cache -> "account-service:" + KEY_VERSION + ":" + cache + "::")
                .serializeValuesWith(SerializationPair.fromSerializer(
                        new Jackson2JsonRedisSerializer<>(objectMapper, CustomerResponse.class)));
        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(customerProfiles)
                .initialCacheNames(Set.of(CUSTOMERS, CUSTOMERS_BY_LOGIN))
                .disableCreateOnMissingCache()
                .transactionAware()
                .build();
    }

    @Override
    public CacheErrorHandler errorHandler() {
        return new LoggingCacheErrorHandler();
    }
}
