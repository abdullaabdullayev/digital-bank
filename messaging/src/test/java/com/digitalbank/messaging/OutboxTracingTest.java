package com.digitalbank.messaging;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import static org.assertj.core.api.Assertions.assertThat;

class OutboxTracingTest {

    private final StaticListableBeanFactory noBeans = new StaticListableBeanFactory();
    private final OutboxTracing tracing =
            new OutboxTracing(noBeans.getBeanProvider(Tracer.class), noBeans.getBeanProvider(Propagator.class));

    @Test
    void withoutTracingNothingIsStoredAndWorkStillRuns() {
        assertThat(tracing.currentTraceParent()).isNull();
        assertThat(tracing.inStoredContext("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
                "outbox publish test", () -> "sent")).isEqualTo("sent");
        assertThat(tracing.inStoredContext(null, "outbox publish test", () -> "sent")).isEqualTo("sent");
    }
}
