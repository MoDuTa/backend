package com.moduta.common.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.response.ApiResponse;
import java.util.List;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.service.HttpServiceClientPropertiesAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.service.HttpServiceClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.service.registry.ImportHttpServices;

class InternalClientTest {

    @RegisterExtension
    static final WireMockExtension CENTRAL = WireMockExtension.newInstance().build();

    @RegisterExtension
    static final WireMockExtension SEOUL = WireMockExtension.newInstance().build();

    @RegisterExtension
    static final WireMockExtension DAEJEON = WireMockExtension.newInstance().build();

    record Item(String name) {}

    interface PaymentClient {
        @GetExchange("/internal/payment/items/{id}")
        ApiResponse<Item> get(@PathVariable String id, @RequestParam String q);

        @PostExchange("/internal/payment/items")
        ApiResponse<Item> create(@RequestBody Item item);

        @PostExchange("/internal/payment/items")
        ApiResponse<Item> create(@RequestHeader("Idempotency-Key") String key, @RequestBody Item item);
    }

    interface SlowPaymentClient {
        @PostExchange("/internal/payment/items")
        ApiResponse<Item> create(@RequestHeader("Idempotency-Key") String key, @RequestBody Item item);
    }

    interface BikeClient {
        @GetExchange("/internal/bike/items")
        ApiResponse<Item> get(@RequestHeader(name = "X-Tenant-ID", required = false) @Nullable String tenantId);
    }

    interface OutsideClient {
        @GetExchange("/predict")
        String predict();
    }

    @Configuration
    @ImportHttpServices(group = "payment", types = PaymentClient.class)
    @ImportHttpServices(group = "payment--slow", types = SlowPaymentClient.class)
    @ImportHttpServices(group = "bike", types = BikeClient.class)
    @ImportHttpServices(group = "prediction-ai", types = OutsideClient.class)
    static class ClientConfig {}

    @Configuration
    @ImportHttpServices(group = "rental", types = OutsideClient.class)
    static class AmbiguousConfig {}

    @AfterEach
    void clearLogContext() {
        LogContext.clear();
    }

    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        DeploymentAutoConfiguration.class,
                        JacksonAutoConfiguration.class,
                        HttpClientAutoConfiguration.class,
                        HttpServiceClientPropertiesAutoConfiguration.class,
                        RestClientAutoConfiguration.class,
                        HttpServiceClientAutoConfiguration.class,
                        ClientAutoConfiguration.class))
                .withPropertyValues(
                        "moduta.internal.token=my-token",
                        "moduta.client.timeout=300ms",
                        "moduta.local.ports.payment.central=" + CENTRAL.getPort(),
                        "moduta.local.ports.bike.region-001=" + SEOUL.getPort(),
                        "moduta.local.ports.bike.region-002=" + DAEJEON.getPort(),
                        "spring.http.serviceclient.prediction-ai.base-url=" + CENTRAL.baseUrl());
    }

    private static void asCentral(Consumer<ApplicationContext> test, String... properties) {
        runner().withUserConfiguration(ClientConfig.class)
                .withPropertyValues("moduta.service-name=billing", "moduta.scope=CENTRAL")
                .withPropertyValues(properties)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    test.accept(context);
                });
    }

    private static void asSeoul(Consumer<ApplicationContext> test) {
        runner().withUserConfiguration(ClientConfig.class)
                .withPropertyValues("moduta.service-name=report", "moduta.scope=REGION", "moduta.tenant-id=001")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    test.accept(context);
                });
    }

    @Test
    @DisplayName("규격 3.2 중앙끼리 부르면 내부 헤더와 지금 요청 번호가 붙고 지자체 번호는 없다")
    void callsCentralFromCentral() {
        CENTRAL.stubFor(get(urlPathEqualTo("/internal/payment/items/a%2Fb"))
                .willReturn(okJson("{\"data\":{\"name\":\"이용권\"}}")));
        LogContext.put(LogContext.REQUEST_ID, "req-1");

        asCentral(context -> assertThat(context.getBean(PaymentClient.class)
                        .get("a/b", "한글 1&2")
                        .data()
                        .name())
                .isEqualTo("이용권"));

        CENTRAL.verify(getRequestedFor(urlPathEqualTo("/internal/payment/items/a%2Fb"))
                .withQueryParam("q", equalTo("한글 1&2"))
                .withHeader("X-Internal-Service", equalTo("billing"))
                .withHeader("X-Internal-Token", equalTo("my-token"))
                .withHeader("X-Request-ID", equalTo("req-1"))
                .withHeader("X-Tenant-ID", absent()));
    }

    @Test
    @DisplayName("규격 3.2 지역 서비스는 자기 지자체 번호를 붙여 자기 지역과 중앙만 부른다")
    void callsFromRegion() {
        CENTRAL.stubFor(post("/internal/payment/items").willReturn(okJson("{\"data\":{\"name\":\"a\"}}")));
        SEOUL.stubFor(get("/internal/bike/items").willReturn(okJson("{\"data\":{\"name\":\"b\"}}")));

        asSeoul(context -> {
            context.getBean(PaymentClient.class).create(new Item("a"));
            context.getBean(BikeClient.class).get(null);
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> context.getBean(BikeClient.class).get("002"));
        });

        CENTRAL.verify(postRequestedFor(urlEqualTo("/internal/payment/items"))
                .withHeader("X-Internal-Service", equalTo("report"))
                .withHeader("X-Tenant-ID", equalTo("001"))
                .withHeader("X-Request-ID", matching("[0-9a-f-]{36}")));
        SEOUL.verify(getRequestedFor(urlEqualTo("/internal/bike/items")).withHeader("X-Tenant-ID", equalTo("001")));
        DAEJEON.verify(0, getRequestedFor(urlEqualTo("/internal/bike/items")));
    }

    @Test
    @DisplayName("설계 3장 중앙이 지역을 부를 때는 X-Tenant-ID로 지역을 고르고, 번호가 없으면 부르지 않는다")
    void choosesRegionByTenantId() {
        DAEJEON.stubFor(get("/internal/bike/items").willReturn(okJson("{\"data\":{\"name\":\"대전\"}}")));

        asCentral(context -> {
            BikeClient bike = context.getBean(BikeClient.class);
            assertThat(bike.get("002").data().name()).isEqualTo("대전");
            assertThatIllegalArgumentException().isThrownBy(() -> bike.get(null));
        });
    }

    @Test
    @DisplayName("규격 6장 상대의 오류 응답을 상태와 코드를 담은 공통 예외로 바꾼다")
    void convertsErrorResponse() {
        CENTRAL.stubFor(post("/internal/payment/items")
                .willReturn(aResponse()
                        .withStatus(409)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":\"PAY_X\",\"message\":\"m\",\"requestId\":\"r\"}")));
        asCentral(context -> assertThatExceptionOfType(RemoteCallException.class)
                .isThrownBy(() -> context.getBean(PaymentClient.class).create(new Item("a")))
                .satisfies(e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.hasCode("PAY_X")).isTrue();
                    assertThat(e.isNoResponse()).isFalse();
                }));

        CENTRAL.stubFor(post("/internal/payment/items").willReturn(serverError().withBody("<html>")));
        asCentral(context -> assertThatExceptionOfType(RemoteCallException.class)
                .isThrownBy(() -> context.getBean(PaymentClient.class).create("k", new Item("a")))
                .satisfies(e -> assertThat(e.getCode()).isNull()));
        // 답을 받았으면 멱등 키가 있어도 다시 부르지 않는다
        CENTRAL.verify(
                1, postRequestedFor(urlEqualTo("/internal/payment/items")).withHeader("Idempotency-Key", equalTo("k")));
    }

    @Test
    @DisplayName("규격 3.2 제한 시간 안에 답이 없으면 '응답 없음'이고, 멱등 키가 없으면 다시 부르지 않는다")
    void timesOutWithoutRetry() {
        CENTRAL.stubFor(post("/internal/payment/items")
                .willReturn(okJson("{\"data\":{\"name\":\"a\"}}").withFixedDelay(1_000)));

        asCentral(context -> assertThatExceptionOfType(RemoteCallException.class)
                .isThrownBy(() -> context.getBean(PaymentClient.class).create(new Item("a")))
                .satisfies(e -> assertThat(e.isNoResponse()).isTrue()));

        CENTRAL.verify(1, postRequestedFor(urlEqualTo("/internal/payment/items")));
    }

    @Test
    @DisplayName("규격 3.2 재시도를 켠 상대는 응답이 없거나 본문이 끊겼을 때 같은 멱등 키로 다시 부른다")
    void retriesWithIdempotencyKey() {
        CENTRAL.stubFor(post("/internal/payment/items")
                .inScenario("retry")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(200).withFault(Fault.RANDOM_DATA_THEN_CLOSE))
                .willSetStateTo("up"));
        CENTRAL.stubFor(post("/internal/payment/items")
                .inScenario("retry")
                .whenScenarioStateIs("up")
                .willReturn(okJson("{\"data\":{\"name\":\"a\"}}")));

        asCentral(
                context -> assertThat(context.getBean(PaymentClient.class)
                                .create("key-1", new Item("a"))
                                .data()
                                .name())
                        .isEqualTo("a"),
                "moduta.client.groups.payment.retries=1");

        CENTRAL.verify(
                2,
                postRequestedFor(urlEqualTo("/internal/payment/items"))
                        .withHeader("Idempotency-Key", equalTo("key-1"))
                        .withRequestBody(equalTo("{\"name\":\"a\"}")));
    }

    @Test
    @DisplayName("규격 3.2 멱등 키가 있어도 재시도를 켜지 않은 상대는 한 번만 부른다")
    void doesNotRetryByDefault() {
        CENTRAL.stubFor(post("/internal/payment/items")
                .willReturn(aResponse().withStatus(200).withFault(Fault.RANDOM_DATA_THEN_CLOSE)));

        asCentral(context -> assertThatExceptionOfType(RemoteCallException.class)
                .isThrownBy(() -> context.getBean(PaymentClient.class).create("key-1", new Item("a")))
                .satisfies(e -> assertThat(e.isNoResponse()).isTrue()));

        CENTRAL.verify(1, postRequestedFor(urlEqualTo("/internal/payment/items")));
    }

    @Test
    @DisplayName("규격 3.2 같은 상대라도 그룹을 나누면 제한 시간을 다르게 둔다")
    void separatesTimeoutByGroup() {
        CENTRAL.stubFor(post("/internal/payment/items")
                .willReturn(okJson("{\"data\":{\"name\":\"a\"}}").withFixedDelay(1_000)));

        asCentral(
                context -> {
                    assertThatExceptionOfType(RemoteCallException.class)
                            .isThrownBy(
                                    () -> context.getBean(PaymentClient.class).create("k", new Item("a")));
                    assertThat(context.getBean(SlowPaymentClient.class)
                                    .create("k", new Item("a"))
                                    .data()
                                    .name())
                            .isEqualTo("a");
                },
                "moduta.client.groups.payment--slow.timeout=5s");

        CENTRAL.verify(
                2,
                postRequestedFor(urlEqualTo("/internal/payment/items"))
                        .withHeader("X-Internal-Token", equalTo("my-token")));
    }

    @Test
    @DisplayName("규격 3.2 없는 그룹의 설정이나 잘못된 값을 적으면 뜨지 않는다")
    void rejectsWrongGroupSettings() {
        for (String wrong : List.of("paymnet.timeout=5s", "payment.timeout=0s", "payment.retries=-1")) {
            runner().withUserConfiguration(ClientConfig.class)
                    .withPropertyValues(
                            "moduta.service-name=billing", "moduta.scope=CENTRAL", "moduta.client.groups." + wrong)
                    .run(context -> assertThat(context).as(wrong).hasFailed());
        }
    }

    @Test
    @DisplayName("규격 3.2 DB 트랜잭션 안에서 부르면 보내지 않고 실패한다")
    void refusesInsideTransaction() {
        asCentral(context -> {
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                assertThatIllegalStateException()
                        .isThrownBy(() -> context.getBean(PaymentClient.class).create(new Item("a")));
            } finally {
                TransactionSynchronizationManager.setActualTransactionActive(false);
            }
        });

        CENTRAL.verify(0, postRequestedFor(urlEqualTo("/internal/payment/items")));
    }

    @Test
    @DisplayName("설계 7.5 바깥 시스템에는 내부 토큰을 보내지 않는다")
    void keepsTokenInside() {
        CENTRAL.stubFor(get("/predict").willReturn(okJson("ok")));

        asCentral(context -> context.getBean(OutsideClient.class).predict());

        CENTRAL.verify(getRequestedFor(urlEqualTo("/predict")).withHeader("X-Internal-Token", absent()));
    }

    @Test
    @DisplayName("설계 2장 모듈이 둘인 rental은 어느 쪽인지 적지 않으면 뜨지 않는다")
    void rejectsAmbiguousRental() {
        runner().withUserConfiguration(AmbiguousConfig.class)
                .withPropertyValues("moduta.service-name=billing", "moduta.scope=CENTRAL")
                .run(context -> assertThat(context).hasFailed());
    }
}
