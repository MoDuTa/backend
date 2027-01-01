package com.moduta.common.core.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import brave.Tags;
import brave.handler.MutableSpan;
import brave.handler.SpanHandler.Cause;
import brave.propagation.TraceContext;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import zipkin2.reporter.Encoding;
import zipkin2.reporter.brave.MutableSpanBytesEncoder;

class SpanCleanerTest {

    private static final String DUPLICATE = "Key (login_id)=(hong) already exists";

    private final MutableSpan span = new MutableSpan();

    private void clean() {
        boolean kept = new SpanCleaner("region-001")
                .end(TraceContext.newBuilder().traceId(1).spanId(2).build(), span, Cause.FINISHED);
        assertThat(kept).isTrue();
    }

    /** Zipkin으로 나가는 그대로의 글 */
    private String sent() {
        span.traceId("1");
        span.id("2");
        return new String(
                MutableSpanBytesEncoder.create(Encoding.JSON, Tags.ERROR).encode(span), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("설계 7.9 주소의 ? 뒤를 지우고 경로는 남긴다")
    void removesQuery() {
        span.tag("http.url", "http://rental.region-001:8080/internal/rental/rides/R-1?phone=01012345678");
        span.tag("uri", "/internal/rental/rides/{id}?phone={phone}");

        clean();

        assertThat(span.tag("http.url")).isEqualTo("http://rental.region-001:8080/internal/rental/rides/R-1");
        assertThat(span.tag("uri")).isEqualTo("/internal/rental/rides/{id}");
    }

    @Test
    @DisplayName("설계 7.9 배포된 곳을 적는다")
    void tagsRegion() {
        clean();

        assertThat(span.tag("moduta.region")).isEqualTo("region-001");
    }

    @Test
    @DisplayName("설계 7.9 예외의 문구는 지우고 클래스 이름과 실패 표시만 남긴다")
    void removesMessage() {
        span.error(new IllegalStateException(DUPLICATE));

        clean();

        assertThat(span.tag("error")).isEqualTo("true");
        assertThat(span.tag("exception")).isEqualTo("IllegalStateException");
        assertThat(sent()).doesNotContain("hong", "login_id");
    }

    @Test
    @DisplayName("설계 7.9 이미 error 태그에 들어간 문구도 지운다")
    void removesMessageInTag() {
        span.tag("error", DUPLICATE);

        clean();

        assertThat(span.tag("error")).isEqualTo("true");
        assertThat(sent()).doesNotContain("hong");
    }

    @Test
    @DisplayName("설계 7.9 Redis가 돌려준 오류의 문구는 지우고 실패로 표시하지 않는다")
    void removesRedisMessage() {
        span.tag("lettuce.command.error", "ERR unknown command 'hong'");

        clean();

        assertThat(span.tag("error")).isNull();
        assertThat(sent()).doesNotContain("hong", "lettuce.command.error");
    }

    @Test
    @DisplayName("설계 7.9 Spring이 적은 예외 이름은 바꾸지 않는다")
    void keepsExceptionName() {
        span.tag("exception", "RemoteCallException");
        span.error(new IllegalStateException(DUPLICATE));

        clean();

        assertThat(span.tag("exception")).isEqualTo("RemoteCallException");
    }

    @ParameterizedTest
    @CsvSource({"status, 409", "status, 404", "http.status_code, 401"})
    @DisplayName("설계 7.9 업무 거절(4xx)에는 실패 표시를 붙이지 않고 문구도 남기지 않는다")
    void doesNotMarkRejection(String tag, String status) {
        span.tag(tag, status);
        span.error(new IllegalStateException(DUPLICATE));

        clean();

        assertThat(span.tag("error")).isNull();
        assertThat(sent()).doesNotContain("\"error\"", "hong");
    }

    @ParameterizedTest
    @CsvSource({"status, 500", "status, 503", "http.status_code, 502"})
    @DisplayName("설계 7.9 5xx는 예외를 처리해 응답했어도 실패로 표시한다")
    void marksServerError(String tag, String status) {
        span.tag(tag, status);

        clean();

        assertThat(span.tag("error")).isEqualTo("true");
    }

    @Test
    @DisplayName("설계 7.9 응답을 받지 못했으면 실패로 표시한다")
    void marksNoResponse() {
        span.tag("status", "IO_ERROR");
        span.error(new java.io.IOException("connect"));

        clean();

        assertThat(span.tag("error")).isEqualTo("true");
        assertThat(span.tag("exception")).isEqualTo("IOException");
    }

    @ParameterizedTest
    @EnumSource(names = "FINISHED", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("설계 7.9 끝나지 않고 버려진 기록은 보내지 않는다")
    void dropsUnfinished(Cause cause) {
        boolean kept = new SpanCleaner("region-001")
                .end(TraceContext.newBuilder().traceId(1).spanId(2).build(), span, cause);

        assertThat(kept).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"200", "302"})
    @DisplayName("설계 7.9 성공한 요청에는 실패 표시가 없다")
    void doesNotMarkSuccess(String status) {
        span.tag("status", status);

        clean();

        assertThat(span.tag("error")).isNull();
    }
}
