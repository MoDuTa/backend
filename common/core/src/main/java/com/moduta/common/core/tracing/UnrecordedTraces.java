package com.moduta.common.core.tracing;

import brave.Tracer;
import brave.propagation.TraceContextOrSamplingFlags;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.brave.bridge.BraveSpan;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * 기록하지 않는 추적을 만든다.
 *
 * <p>추적 범위를 아예 만들지 않으면 그 아래의 호출이 저마다 새 추적을 시작한다. 기록하지 않는다고 표시한 추적을 만들면 아래의 작업과 부른 서비스까지 그 표시를 이어받는다.
 */
@RequiredArgsConstructor
final class UnrecordedTraces {

    private final Tracer tracer;

    Span start() {
        return BraveSpan.fromBrave(tracer.nextSpan(TraceContextOrSamplingFlags.NOT_SAMPLED));
    }

    /** 이어받을 추적이 있으면 그것을, 없으면 기록하지 않는 추적을 돌려준다. */
    @Nullable
    Span unlessContinued(@Nullable Span parent) {
        return parent == null && tracer.currentSpan() == null ? start() : parent;
    }
}
