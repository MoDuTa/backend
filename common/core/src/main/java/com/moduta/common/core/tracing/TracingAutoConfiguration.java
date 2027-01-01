package com.moduta.common.core.tracing;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.core.deployment.DeploymentNames;
import io.micrometer.observation.transport.ReceiverContext;
import io.micrometer.observation.transport.SenderContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.brave.bridge.BraveTracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.micrometer.tracing.autoconfigure.MicrometerTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.brave.autoconfigure.BraveAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

/**
 * 분산 추적의 규칙을 넣는다(디렉터리 설계 7.9).
 *
 * <p>{@code management.tracing.export.enabled}가 켜진 배포에서만 추적기가 생기고, 추적기가 없으면 여기 있는 것도 만들지 않는다.
 */
@AutoConfiguration(
        after = {BraveAutoConfiguration.class, DeploymentAutoConfiguration.class},
        before = MicrometerTracingAutoConfiguration.class)
@ConditionalOnClass({BraveTracer.class, BraveAutoConfiguration.class})
@ConditionalOnBean({brave.Tracer.class, DeploymentNames.class})
public class TracingAutoConfiguration {

    /** Zipkin으로 보내는 처리기보다 먼저 돈다. */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    SpanCleaner spanCleaner(DeploymentNames names) {
        return new SpanCleaner(names.namespace());
    }

    @Bean
    UnrecordedTraces unrecordedTraces(brave.Tracer tracer) {
        return new UnrecordedTraces(tracer);
    }

    @Bean
    @Order(MicrometerTracingAutoConfiguration.DEFAULT_TRACING_OBSERVATION_HANDLER_ORDER)
    WorkSpanHandler workSpanHandler(Tracer tracer, UnrecordedTraces unrecorded) {
        return new WorkSpanHandler(tracer, unrecorded);
    }

    @Bean
    @Order(MicrometerTracingAutoConfiguration.SENDER_TRACING_OBSERVATION_HANDLER_ORDER)
    SenderSpanHandler<SenderContext<?>> senderSpanHandler(
            Tracer tracer, Propagator propagator, UnrecordedTraces unrecorded) {
        return new SenderSpanHandler<>(tracer, propagator, unrecorded);
    }

    @Bean
    @Order(MicrometerTracingAutoConfiguration.RECEIVER_TRACING_OBSERVATION_HANDLER_ORDER)
    ReceiverSpanHandler<ReceiverContext<?>> receiverSpanHandler(
            Tracer tracer, Propagator propagator, UnrecordedTraces unrecorded) {
        return new ReceiverSpanHandler<>(tracer, propagator, unrecorded);
    }
}
