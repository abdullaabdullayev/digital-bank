package com.digitalbank.gateway.ratelimit;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/**
 * The gateway's rate limiter answers {@code 429} with an empty body. This filter turns that into
 * the platform's RFC 7807 problem format and adds {@code Retry-After}, so clients handle it like
 * any other error.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class TooManyRequestsFilter implements WebFilter {

    private static final byte[] BODY = """
            {"type":"urn:digital-bank:error:rate-limited","title":"Too many requests","status":429,\
            "detail":"Request rate limit exceeded; retry later","code":"RATE_LIMITED"}"""
            .getBytes(StandardCharsets.UTF_8);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpResponse original = exchange.getResponse();
        ServerHttpResponseDecorator decorated = new ServerHttpResponseDecorator(original) {
            @Override
            public Mono<Void> setComplete() {
                if (HttpStatus.TOO_MANY_REQUESTS.equals(getStatusCode())) {
                    getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
                    getHeaders().set("Retry-After", "1");
                    DataBuffer buffer = bufferFactory().wrap(BODY);
                    return writeWith(Mono.just(buffer));
                }
                return super.setComplete();
            }
        };
        return chain.filter(exchange.mutate().response(decorated).build());
    }
}
