package com.digitalbank.gateway.ratelimit;

import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.security.Principal;
import java.util.Optional;

/**
 * Rate limits are counted per user: the key is the token's {@code sub} claim, so one user cannot
 * use up another user's quota, and a user cannot escape the limit by switching IP. Calls without a
 * user (none reach the routes today, the security filter rejects them first) fall back to the
 * client IP.
 * <p>
 * The counters live in Redis ({@code RedisRateLimiter}, a token bucket run as an atomic Lua
 * script), so the limit holds across all gateway instances. If Redis is unavailable the limiter
 * lets requests through and logs the error: losing rate limiting briefly is better than losing
 * the whole API.
 */
@Configuration
public class RateLimitConfig {

    @Bean
    KeyResolver userKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .map(Principal::getName)
                .map(name -> "user:" + name)
                .switchIfEmpty(Mono.fromSupplier(() -> "ip:" + Optional
                        .ofNullable(exchange.getRequest().getRemoteAddress())
                        .map(InetSocketAddress::getAddress)
                        .map(Object::toString)
                        .orElse("unknown")));
    }
}
