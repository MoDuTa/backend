package com.moduta.common.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.registry.ImportHttpServices;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 서비스 하나를 실제로 띄우고 자기 자신을 불러, Zipkin에 도착한 기록을 본다. */
@ExtendWith(OutputCaptureExtension.class)
class TracingTest {

    private static final String TOKEN = "test";
    private static final String TRACE_ID = "0af7651916cd43dd8448eb211c80319c";

    @RegisterExtension
    static final WireMockExtension ZIPKIN = WireMockExtension.newInstance().build();

    private final int port = TestSocketUtils.findAvailableTcpPort();

    private @Nullable ConfigurableApplicationContext app;

    interface PaymentClient {
        @GetExchange("/internal/payment/items/{id}")
        String item(@PathVariable String id, @RequestParam String name);
    }

    interface BillingClient {
        @GetExchange("/internal/billing/items")
        String items();
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableScheduling
    @ImportHttpServices(group = "payment", types = PaymentClient.class)
    @ImportHttpServices(group = "billing", types = BillingClient.class)
    @Import({Api.class, Job.class})
    static class App {}

    /** 받은 요청의 traceparent와 그때의 로그 값 */
    record Received(@Nullable String traceparent, Map<String, String> log) {}

    @RestController
    static class Api {

        final Map<String, Received> received = new ConcurrentHashMap<>();
        private final PaymentClient payment;
        private final BillingClient billing;

        Api(PaymentClient payment, BillingClient billing) {
            this.payment = payment;
            this.billing = billing;
        }

        @AllowedCallers(ServiceModule.PAYMENT)
        @GetMapping("/internal/payment/orders/{id}")
        String order(@PathVariable String id, @RequestParam String name) {
            return id.equals("no-response") ? billing.items() : payment.item(id, name);
        }

        @AllowedCallers(ServiceModule.PAYMENT)
        @GetMapping("/internal/payment/items/{id}")
        ResponseEntity<String> item(
                @PathVariable String id,
                @RequestParam String name,
                @RequestHeader(name = "traceparent", required = false) @Nullable String traceparent) {
            received.put(id, new Received(traceparent, MDC.getCopyOfContextMap()));
            LoggerFactory.getLogger(TracingTest.class).info("item {}", id);
            return switch (id) {
                case "duplicate" ->
                    throw new DataIntegrityViolationException("Key (login_id)=(" + name + ") already exists");
                case "rejected" -> ResponseEntity.status(409).body("{\"code\":\"PAY_REJECTED\"}");
                default -> ResponseEntity.ok("ok");
            };
        }
    }

    static class Job {

        private final PaymentClient payment;

        Job(PaymentClient payment) {
            this.payment = payment;
        }

        @Scheduled(initialDelay = 0, fixedDelay = 3_600_000)
        void run() throws InterruptedException {
            payment.item("job", "a");
            Thread worker = Thread.ofVirtual().start(() -> payment.item("job-worker", "a"));
            worker.join();
        }
    }

    private void start(String... arguments) throws Exception {
        ZIPKIN.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(202)));
        String hash = HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(TOKEN.getBytes(StandardCharsets.UTF_8)));
        app = new SpringApplicationBuilder(App.class)
                .run(Stream.concat(
                                Stream.of(
                                        "--moduta.service-name=payment",
                                        "--moduta.scope=CENTRAL",
                                        "--moduta.internal.token=" + TOKEN,
                                        "--moduta.internal.token-hashes.payment.central=" + hash,
                                        "--moduta.local.ports.payment.central=" + port,
                                        "--moduta.local.ports.billing.central="
                                                + TestSocketUtils.findAvailableTcpPort(),
                                        "--management.tracing.export.zipkin.endpoint=" + ZIPKIN.baseUrl()
                                                + "/api/v2/spans",
                                        "--management.tracing.sampling.probability=1.0"),
                                Stream.of(arguments))
                        .toArray(String[]::new));
    }

    private void startTraced(String... arguments) throws Exception {
        start(Stream.concat(Stream.of("--management.tracing.export.enabled=true"), Stream.of(arguments))
                .toArray(String[]::new));
    }

    @AfterEach
    void stop() {
        if (app != null) {
            app.close();
        }
    }

    private int call(String path, String... headers) {
        RestClient.RequestHeadersSpec<?> request = RestClient.create("http://localhost:" + port)
                .get()
                .uri(path)
                .header(ModutaHeaders.INTERNAL_SERVICE, "payment")
                .header(ModutaHeaders.INTERNAL_TOKEN, TOKEN);
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return request.exchange((sent, response) -> response.getStatusCode().value());
    }

    private Received received(String id) {
        return app.getBean(Api.class).received.get(id);
    }

    private static List<JsonNode> sent() {
        List<JsonNode> spans = new ArrayList<>();
        ZIPKIN.findAll(postRequestedFor(urlEqualTo("/api/v2/spans")))
                .forEach(request ->
                        JsonMapper.shared().readTree(request.getBodyAsString()).forEach(spans::add));
        return spans;
    }

    private static Predicate<JsonNode> path(String path) {
        return span -> span.path("tags").path("http.url").asString("").endsWith(path);
    }

    /** 그 경로를 받은 기록이 도착할 때까지 기다려, 같은 추적의 기록을 모두 돌려준다. */
    private static List<JsonNode> trace(String path) {
        await().until(() -> sent().stream()
                .anyMatch(path(path).and(span -> span.path("kind").asString("").equals("SERVER"))));
        String traceId = sent().stream()
                .filter(path(path))
                .findFirst()
                .orElseThrow()
                .path("traceId")
                .asString();
        return sent().stream()
                .filter(span -> span.path("traceId").asString().equals(traceId))
                .toList();
    }

    private static JsonNode only(List<JsonNode> spans, String kind, String path) {
        List<JsonNode> found = spans.stream()
                .filter(span -> span.path("kind").asString("").equals(kind))
                .filter(path(path))
                .toList();
        assertThat(found).hasSize(1);
        return found.getFirst();
    }

    private static @Nullable String tag(JsonNode span, String name) {
        return span.path("tags").path(name).asStringOpt().orElse(null);
    }

    @Test
    @DisplayName("설계 7.9 부른 서비스까지 한 추적으로 이어지고, 기록마다 배포된 곳이 있으며 ? 뒤는 남지 않는다")
    void continuesAcrossServices() throws Exception {
        startTraced();

        assertThat(call("/internal/payment/orders/1?name=hong")).isEqualTo(200);

        List<JsonNode> spans = trace("/internal/payment/orders/1");
        JsonNode order = only(spans, "SERVER", "/internal/payment/orders/1");
        JsonNode client = only(spans, "CLIENT", "/internal/payment/items/1");
        JsonNode item = only(spans, "SERVER", "/internal/payment/items/1");
        assertThat(client.path("parentId")).isEqualTo(order.path("id"));
        assertThat(item.path("parentId")).isEqualTo(client.path("id"));
        assertThat(spans).allSatisfy(span -> {
            assertThat(tag(span, "moduta.region")).isEqualTo("central");
            assertThat(tag(span, "error")).isNull();
            assertThat(span.path("localEndpoint").path("serviceName").asString())
                    .isEqualTo("payment");
            assertThat(span.toString()).doesNotContain("?", "hong");
        });
    }

    @Test
    @DisplayName("설계 7.9 DB 중복 오류가 나도 저장하려던 값은 남지 않고, 부른 쪽과 받은 쪽 모두 실패로 표시한다")
    void hidesErrorMessage() throws Exception {
        startTraced();

        assertThat(call("/internal/payment/orders/duplicate?name=hong")).isGreaterThanOrEqualTo(500);

        List<JsonNode> spans = trace("/internal/payment/orders/duplicate");
        assertThat(spans)
                .hasSizeGreaterThanOrEqualTo(3)
                .allSatisfy(span -> assertThat(span.toString()).doesNotContain("hong", "login_id", "already exists"));
        assertThat(tag(only(spans, "SERVER", "/items/duplicate"), "error")).isEqualTo("true");
        assertThat(tag(only(spans, "CLIENT", "/items/duplicate"), "error")).isEqualTo("true");
    }

    @Test
    @DisplayName("설계 7.9 업무 거절(4xx)은 부른 쪽에서도 실패로 표시하지 않는다")
    void doesNotMarkRejection() throws Exception {
        startTraced();

        call("/internal/payment/orders/rejected?name=hong");

        List<JsonNode> spans = trace("/internal/payment/orders/rejected");
        assertThat(tag(only(spans, "SERVER", "/items/rejected"), "error")).isNull();
        JsonNode client = only(spans, "CLIENT", "/items/rejected");
        assertThat(tag(client, "status")).isEqualTo("409");
        assertThat(tag(client, "error")).isNull();
        assertThat(client.toString()).doesNotContain("PAY_REJECTED");
    }

    @Test
    @DisplayName("설계 7.9 상대가 응답하지 않으면 부른 쪽에 실패를 표시한다")
    void marksNoResponse() throws Exception {
        startTraced();

        call("/internal/payment/orders/no-response?name=hong");

        JsonNode client = only(trace("/internal/payment/orders/no-response"), "CLIENT", "/internal/billing/items");
        assertThat(tag(client, "error")).isEqualTo("true");
        assertThat(tag(client, "exception")).isNotEqualTo("none");
    }

    @Test
    @DisplayName("설계 7.9 상태 확인, 지표 수집, 주기 작업과 그 작업이 부른 서비스는 기록하지 않는다")
    void skipsProbesAndJobs() throws Exception {
        startTraced();
        await().until(() -> received("job-worker") != null);
        assertThat(call("/actuator/health/liveness")).isEqualTo(200);
        call("/actuator/prometheus");

        call("/internal/payment/orders/after?name=a");

        trace("/internal/payment/orders/after");
        assertThat(received("job").traceparent()).endsWith("-00");
        assertThat(received("job-worker").traceparent()).endsWith("-00");
        assertThat(sent())
                .noneMatch(span -> span.toString().contains("/actuator")
                        || span.toString().contains("job")
                        || span.path("name").asString("").contains("task"));
    }

    @Test
    @DisplayName("공통 규격 2.2 traceparent는 이어받고 b3 형식은 무시한다")
    void readsOnlyW3c() throws Exception {
        startTraced();

        call("/internal/payment/items/w3c?name=a", "traceparent", "00-" + TRACE_ID + "-b7ad6b7169203331-01");
        call("/internal/payment/items/b3?name=a", "b3", TRACE_ID + "-b7ad6b7169203331-1");

        assertThat(trace("/items/w3c").getFirst().path("traceId").asString()).isEqualTo(TRACE_ID);
        assertThat(trace("/items/b3").getFirst().path("traceId").asString()).isNotEqualTo(TRACE_ID);
    }

    @Test
    @DisplayName("설계 7.9 로그 한 줄에 요청 번호와 추적 번호가 함께 남는다")
    void logsTraceId(CapturedOutput output) throws Exception {
        startTraced("--logging.structured.format.console=ecs");

        call("/internal/payment/items/logged?name=a", ModutaHeaders.REQUEST_ID, "req-1");

        JsonNode span = only(trace("/items/logged"), "SERVER", "/items/logged");
        JsonNode line = output.getOut()
                .lines()
                .filter(each -> each.contains("item logged"))
                .findFirst()
                .map(JsonMapper.shared()::readTree)
                .orElseThrow();
        assertThat(line.path("traceId")).isEqualTo(span.path("traceId"));
        assertThat(line.path("spanId")).isEqualTo(span.path("id"));
        assertThat(line.path("requestId").asString()).isEqualTo("req-1");
        assertThat(line.path("service").path("name").asString()).isEqualTo("payment");
    }

    @Test
    @DisplayName("설계 7.9 Zipkin이 받지 않아도 요청은 그대로 처리된다")
    void worksWithoutZipkin() throws Exception {
        startTraced("--management.tracing.export.zipkin.endpoint=http://localhost:"
                + TestSocketUtils.findAvailableTcpPort() + "/api/v2/spans");

        assertThat(call("/internal/payment/orders/1?name=a")).isEqualTo(200);
    }

    @Test
    @DisplayName("설계 7.9 켜지 않으면 추적이 없던 때와 같다. 헤더와 로그에 추적 번호가 없고 아무것도 보내지 않는다")
    void doesNothingByDefault() throws Exception {
        start();

        assertThat(call("/internal/payment/orders/off?name=a")).isEqualTo(200);

        assertThat(received("off").traceparent()).isNull();
        assertThat(received("off").log()).doesNotContainKeys("traceId", "spanId");
        assertThat(app.getBeanNamesForType(brave.Tracer.class)).isEmpty();
        assertThat(app.getBeanNamesForType(io.micrometer.tracing.Tracer.class)).isEmpty();
        app.close();
        assertThat(sent()).isEmpty();
    }
}
