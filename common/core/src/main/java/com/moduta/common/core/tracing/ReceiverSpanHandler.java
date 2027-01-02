package com.moduta.common.core.tracing;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.transport.ReceiverContext;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.PropagatingReceiverTracingObservationHandler;
import io.micrometer.tracing.propagation.Propagator;

/** 받은 요청과 이벤트. 상태 확인과 지표 수집({@code /actuator})은 기록하지 않는다. */
final class ReceiverSpanHandler<T extends ReceiverContext<?>> extends PropagatingReceiverTracingObservationHandler<T> {

    private final UnrecordedTraces unrecorded;

    ReceiverSpanHandler(Tracer tracer, Propagator propagator, UnrecordedTraces unrecorded) {
        super(tracer, propagator);
        this.unrecorded = unrecorded;
    }

    @Override
    public Span.Builder customizeExtractedSpan(T context, Span.Builder builder) {
        KeyValue path = context.getHighCardinalityKeyValue("http.url");
        return path != null && path.getValue().startsWith("/actuator")
                ? builder.setParent(unrecorded.start().context())
                : builder;
    }
}
