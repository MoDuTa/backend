package com.moduta.common.core.tracing;

import io.micrometer.observation.Observation;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import org.jspecify.annotations.Nullable;

/** 서비스 안의 작업과 Redis 명령. 요청이나 이벤트를 처리하는 중일 때만 기록한다. 주기 작업은 기록하지 않는다. */
final class WorkSpanHandler extends DefaultTracingObservationHandler {

    private final UnrecordedTraces unrecorded;

    WorkSpanHandler(Tracer tracer, UnrecordedTraces unrecorded) {
        super(tracer);
        this.unrecorded = unrecorded;
    }

    @Override
    public @Nullable Span getParentSpan(Observation.ContextView context) {
        return unrecorded.unlessContinued(super.getParentSpan(context));
    }
}
