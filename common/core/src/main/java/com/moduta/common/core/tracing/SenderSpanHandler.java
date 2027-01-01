package com.moduta.common.core.tracing;

import io.micrometer.observation.Observation;
import io.micrometer.observation.transport.Kind;
import io.micrometer.observation.transport.SenderContext;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.PropagatingSenderTracingObservationHandler;
import io.micrometer.tracing.propagation.Propagator;
import org.jspecify.annotations.Nullable;

/** 다른 서비스 호출과 Kafka 발행. 호출은 요청이나 이벤트를 처리하는 중일 때만 기록하고, 발행은 아웃박스 발송기가 따로 보내므로 거기서 추적을 시작한다. */
final class SenderSpanHandler<T extends SenderContext<?>> extends PropagatingSenderTracingObservationHandler<T> {

    private final UnrecordedTraces unrecorded;

    SenderSpanHandler(Tracer tracer, Propagator propagator, UnrecordedTraces unrecorded) {
        super(tracer, propagator);
        this.unrecorded = unrecorded;
    }

    @Override
    public @Nullable Span getParentSpan(Observation.ContextView context) {
        Span parent = super.getParentSpan(context);
        boolean isPublishing = context instanceof SenderContext<?> sender && sender.getKind() == Kind.PRODUCER;
        return isPublishing ? parent : unrecorded.unlessContinued(parent);
    }
}
