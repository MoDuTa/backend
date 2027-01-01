package com.moduta.common.core.tracing;

import brave.handler.MutableSpan;
import brave.handler.SpanHandler;
import brave.propagation.TraceContext;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * Zipkin으로 보내기 전에 기록 하나를 다듬는다(디렉터리 설계 7.9).
 *
 * <ul>
 *   <li>주소의 {@code ?} 뒤를 지운다. 검색어 같은 개인정보가 들어갈 수 있다.
 *   <li>예외의 문구를 지우고 클래스 이름만 남긴다. DB 중복 오류의 문구에는 저장하려던 값이 들어 있다. Redis가 돌려준 오류 문구도 지운다.
 *   <li>실패 표시({@code error})는 응답이 5xx이거나, 응답을 받지 못했거나, 이벤트 처리에 실패했을 때만 붙인다. 업무 거절(4xx)에는 붙이지 않는다.
 *   <li>배포된 곳을 {@code moduta.region}에 적는다.
 * </ul>
 */
@RequiredArgsConstructor
final class SpanCleaner extends SpanHandler {

    private static final String ERROR = "error";
    private static final String EXCEPTION = "exception";
    private static final String REDIS_ERROR = "lettuce.command.error";

    private final String region;

    @Override
    public boolean end(TraceContext context, MutableSpan span, Cause cause) {
        // 재시도 토픽의 리스너는 기다릴 시각 전에 이벤트를 받으면 기록을 시작만 하고 끝내지 않는다. 이름과 걸린 시간이 없어 보내지 않는다
        if (cause != Cause.FINISHED) {
            return false;
        }
        span.forEachTag((key, value) -> withoutQuery(value));
        span.removeTag(REDIS_ERROR);
        span.tag("moduta.region", region);
        if (isFailed(span)) {
            if (span.error() != null && span.tag(EXCEPTION) == null) {
                span.tag(EXCEPTION, exceptionName(span.error()));
            }
            span.tag(ERROR, "true");
        } else {
            span.removeTag(ERROR);
        }
        // 남겨 두면 보낼 때 예외의 문구가 error 태그로 들어간다
        span.error(null);
        return true;
    }

    private static String withoutQuery(String value) {
        int query = value.indexOf('?');
        return query < 0 ? value : value.substring(0, query);
    }

    private static boolean isFailed(MutableSpan span) {
        String status = status(span);
        if (status != null && status.startsWith("4")) {
            return false;
        }
        return (status != null && status.startsWith("5")) || span.error() != null || span.tag(ERROR) != null;
    }

    /** HTTP 응답 코드. Spring Cloud Gateway만 이름이 다르다. HTTP가 아니거나 응답을 받지 못했으면 숫자가 아니거나 null이다. */
    private static @Nullable String status(MutableSpan span) {
        String status = span.tag("status");
        return status == null ? span.tag("http.status_code") : status;
    }

    /** Spring Kafka가 감싼 예외는 벗겨서 원인을 적는다. */
    private static String exceptionName(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getClass().getName().startsWith("org.springframework.kafka.")) {
            cause = cause.getCause();
        }
        return cause.getClass().getSimpleName();
    }
}
