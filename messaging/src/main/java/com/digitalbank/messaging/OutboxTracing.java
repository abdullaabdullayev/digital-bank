package com.digitalbank.messaging;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.beans.factory.ObjectProvider;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Carries the trace across the outbox. The relay publishes on its own scheduler thread, long
 * after the request ended, so the trace context would normally be lost there. The writer stores
 * the W3C {@code traceparent} next to the message; the relay opens a child span of it before
 * sending, and the Kafka observation puts that context into the record headers. One trace then
 * covers HTTP request -> outbox -> Kafka -> consumer, across services.
 * <p>
 * Without tracing on the classpath or in tests, everything here is a no-op.
 */
public class OutboxTracing {

    static final String TRACEPARENT = "traceparent";

    private final ObjectProvider<Tracer> tracer;
    private final ObjectProvider<Propagator> propagator;

    public OutboxTracing(ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** The {@code traceparent} of the current span, or {@code null} when nothing is traced. */
    String currentTraceParent() {
        Tracer t = tracer.getIfAvailable();
        Propagator p = propagator.getIfAvailable();
        Span span = t == null ? null : t.currentSpan();
        if (p == null || span == null) {
            return null;
        }
        Map<String, String> carrier = new HashMap<>();
        p.inject(span.context(), carrier, (c, key, value) -> c.put(key, value));
        return carrier.get(TRACEPARENT);
    }

    /** Runs {@code work} in a new span whose parent is the stored context (if any). */
    <T> T inStoredContext(String traceParent, String spanName, Supplier<T> work) {
        Tracer t = tracer.getIfAvailable();
        Propagator p = propagator.getIfAvailable();
        if (t == null || p == null || traceParent == null) {
            return work.get();
        }
        Span span = p.extract(Map.of(TRACEPARENT, traceParent), (c, key) -> c.get(key))
                .name(spanName)
                .kind(Span.Kind.PRODUCER)
                .start();
        try (Tracer.SpanInScope ignored = t.withSpan(span)) {
            return work.get();
        } catch (RuntimeException ex) {
            span.error(ex);
            throw ex;
        } finally {
            span.end();
        }
    }
}
