package com.moduta.prediction.config;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.prediction.application.port.ApiReply;
import com.moduta.prediction.application.port.PredictionApiPort;
import com.moduta.prediction.application.port.PredictionRequest;
import com.moduta.prediction.domain.ops.OpsCenter;
import com.moduta.prediction.domain.refresh.CallReason;
import com.moduta.prediction.domain.refresh.CenterInput;
import com.moduta.prediction.domain.refresh.RefreshInput;
import com.moduta.prediction.domain.refresh.RequestType;
import com.moduta.prediction.domain.refresh.StationAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.ForecastValue;
import com.moduta.prediction.domain.refresh.StationAnswer.MileageValue;
import com.moduta.prediction.domain.refresh.StationAnswer.PlanAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.TruckValue;
import com.moduta.prediction.domain.refresh.StationInput;
import com.moduta.prediction.domain.relocation.CurrentPlan;
import com.moduta.prediction.domain.relocation.StockStandard;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;

/** API 명세서 3.3 AI팀 예측 API. 본문은 명세의 예시를 그대로 옮긴 것이다. */
@ExtendWith(OutputCaptureExtension.class)
class PredictionApiClientTest {

    private static final String TOKEN = "ai-only-secret-for-test";
    private static final String STATION = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String CENTER = "0193d4e7-1da0-7fa4-a501-f4c7b1632051";
    private static final String REQUEST_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632106";
    private static final String FORECAST = "/api/v2/tenants/001/forecast";
    private static final String MILEAGE = "/api/v2/tenants/001/mileage";
    private static final String TRUCK = "/api/v2/tenants/001/truck";
    private static final String READY = "/readyz/001";
    private static final String COMMON_BODY = """
            "tenantId":"001","requestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632106","policySeq":1250,
            "baseTime":"2026-12-28T08:30:00+09:00","bundleVersion":"bundle-001-01",
            "stations":[{"stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
              "centerId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051","operating":true,
              "snapshotAt":"2026-12-28T08:28:00+09:00","receivedAt":"2026-12-28T08:28:05+09:00",
              "capacity":20,"normalInventory":3,"rentals":[2,5,9],"returns":[0,1,4]}]""";
    private static final String TRUCK_BODY = "{" + COMMON_BODY + """
            ,"planType":"TRUCK_TARGETS",
            "centers":[{"centerId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051","operationsAvailable":true,
              "snapshotAt":"2026-12-28T08:27:30+09:00","receivedAt":"2026-12-28T08:27:31+09:00","planVersion":42,
              "activeTruckCount":3,"normalLoad":12,"damagedLoad":2,"freeCapacity":31,
              "stations":[{"stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","pendingDeliveryQty":4,
                "pendingPickupQty":0,"inProgress":false,"arrivalProtected":false,
                "nextEta":"2026-12-28T08:45:00+09:00"}],
              "currentPlan":{"planId":"plan-20261228-0800","validFrom":"2026-12-28T08:00:00+09:00",
                "validUntil":"2026-12-28T10:00:00+09:00",
                "stations":[{"stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","minInventory":5,
                  "targetInventory":10,"maxInventory":18}]}}]}""";

    @RegisterExtension
    static final WireMockExtension AI = WireMockExtension.newInstance().build();

    private final PredictionApiPort api = client(Duration.ofSeconds(5), "http://localhost:" + AI.getPort());

    private static PredictionApiPort client(Duration timeout, String baseUrl) {
        PredictionApiPort[] client = new PredictionApiPort[1];
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .run(context -> client[0] = new RefreshConfig()
                        .predictionApi(
                                new AiProperties(baseUrl, TOKEN, timeout, Duration.ofSeconds(2)),
                                DeploymentNames.region("prediction", new TenantId("001")),
                                new BusinessNumbers(Clock.systemUTC()),
                                context.getBean(JsonMapper.class)));
        return client[0];
    }

    private static OffsetDateTime at(String time) {
        return OffsetDateTime.parse("2026-12-28T" + time + "+09:00");
    }

    private static PredictionRequest request(StationInput station, CenterInput center, RequestType type) {
        return new PredictionRequest(
                REQUEST_ID,
                1250,
                "bundle-001-01",
                new RefreshInput(
                        at("08:30:00"),
                        at("08:28:00"),
                        at("08:28:05"),
                        at("08:27:31"),
                        List.of(station),
                        List.of(center),
                        type,
                        false));
    }

    private static StationInput station() {
        return new StationInput(STATION, CENTER, 20, 3, List.of(2, 5, 9), List.of(0, 1, 4));
    }

    private static OpsCenter ops(int freeCapacity, OffsetDateTime nextArrivalAt) {
        return new OpsCenter(
                CENTER,
                at("08:27:30"),
                42,
                3,
                1,
                12,
                2,
                freeCapacity,
                List.of(new OpsCenter.OpsStation(STATION, 4, 0, false, false, nextArrivalAt)));
    }

    private static PredictionRequest request() {
        CurrentPlan plan = new CurrentPlan(
                CENTER,
                "plan-20261228-0800",
                at("08:00:00"),
                at("10:00:00"),
                List.of(new StockStandard(STATION, 5, 10, 18)));
        return request(station(), new CenterInput(CENTER, ops(31, at("08:45:00")), plan), RequestType.TRUCK_TARGETS);
    }

    private static String response(String station) {
        return """
                {"tenantId":"001","requestId":"%s","policySeq":1250,"baseTime":"2026-12-28T08:30:00+09:00",
                 "cutoff":"2026-12-28T08:28:00+09:00","bundleVersion":"bundle-001-01","planType":"TRUCK_TARGETS",
                 "stations":[%s]}""".formatted(REQUEST_ID, station);
    }

    private static String row(String result) {
        return """
                {"stationId":"%s","centerId":"%s",%s}""".formatted(STATION, CENTER, result);
    }

    private static String result(String api, String value) {
        return """
                "%s":{"available":true,"reason":null,"policy":"M","version":"m-1",
                "validFrom":"2026-12-28T08:30:00+09:00","validUntil":"2026-12-28T08:40:00+09:00","value":%s}""".formatted(api, value);
    }

    private static final String MILEAGE_OK =
            response(row(result("mileage", "{\"rentalMileage\":100,\"returnMileage\":0}")));

    private void mileageAnswers(String body) {
        AI.stubFor(post(MILEAGE).willReturn(okJson(body)));
    }

    @Test
    @DisplayName("API 3.3 트럭은 명세의 본문 그대로, 수요 예측과 마일리지는 요청 종류와 센터 없이 보낸다")
    void sendsBodies() {
        AI.stubFor(post(TRUCK).willReturn(okJson(response(""))));
        AI.stubFor(post(FORECAST).willReturn(okJson(response(""))));
        AI.stubFor(post(MILEAGE).willReturn(okJson(response(""))));
        api.truck(request());
        api.forecast(request());
        api.mileage(request());

        AI.verify(postRequestedFor(urlEqualTo(TRUCK)).withRequestBody(equalToJson(TRUCK_BODY)));
        AI.verify(postRequestedFor(urlEqualTo(FORECAST)).withRequestBody(equalToJson("{" + COMMON_BODY + "}")));
        AI.verify(postRequestedFor(urlEqualTo(MILEAGE)).withRequestBody(equalToJson("{" + COMMON_BODY + "}")));
    }

    @Test
    @DisplayName("API 3.3 모르는 재고와 건수는 키를 빼지 않고 null로, 현황 없는 센터는 현황 항목을 빼고 보낸다")
    void sendsUnknownValues() {
        AI.stubFor(post(TRUCK).willReturn(okJson(response(""))));
        List<Integer> rents = new ArrayList<>(Arrays.asList(3, null, null));
        List<Integer> returns = new ArrayList<>(Arrays.asList(null, null, null));
        api.truck(request(
                new StationInput(STATION, CENTER, 20, null, rents, returns),
                new CenterInput(CENTER, null, null),
                RequestType.TRUCK_TARGETS));

        AI.verify(postRequestedFor(urlEqualTo(TRUCK))
                .withRequestBody(equalToJson("""
                {"tenantId":"001","requestId":"%s","policySeq":1250,"baseTime":"2026-12-28T08:30:00+09:00",
                 "bundleVersion":"bundle-001-01",
                 "stations":[{"stationId":"%s","centerId":"%s","operating":true,
                   "snapshotAt":"2026-12-28T08:28:00+09:00","receivedAt":"2026-12-28T08:28:05+09:00","capacity":20,
                   "normalInventory":null,"rentals":[3,null,null],"returns":[null,null,null]}],
                 "planType":"TRUCK_TARGETS","centers":[{"centerId":"%s","operationsAvailable":false}]}
                """.formatted(REQUEST_ID, STATION, CENTER, CENTER))));
    }

    @Test
    @DisplayName("API 3.3 남은 적재 공간이 음수면 0으로, 다음 도착 예정이 없으면 null로 보낸다")
    void sendsZeroFreeCapacity() {
        AI.stubFor(post(TRUCK).willReturn(okJson(response(""))));
        api.truck(request(station(), new CenterInput(CENTER, ops(-4, null), null), RequestType.TRUCK_TARGETS));
        AI.verify(postRequestedFor(urlEqualTo(TRUCK)).withRequestBody(equalToJson("""
                        {"centers":[{"freeCapacity":0,"stations":[{"nextEta":null}]}]}""", true, true)));
        String body = AI.findAll(postRequestedFor(urlEqualTo(TRUCK))).getFirst().getBodyAsString();
        assertThat(body).contains("\"nextEta\":null").doesNotContain("currentPlan");
    }

    @Test
    @DisplayName("D-PRD-32 AI 전용 토큰과 지자체, 요청 번호를 헤더에 담고 로그에는 토큰을 남기지 않는다")
    void sendsHeaders(CapturedOutput output) {
        AI.stubFor(post(MILEAGE).willReturn(jsonResponse("{\"detail\":\"UNAUTHORIZED\"}", 401)));
        assertThat(api.mileage(request()).failure()).isEqualTo(CallReason.API_ERROR);
        AI.verify(postRequestedFor(urlEqualTo(MILEAGE))
                .withHeader("X-Internal-Service", equalTo("prediction"))
                .withHeader("X-Internal-Token", equalTo(TOKEN))
                .withHeader("X-Tenant-ID", equalTo("001"))
                .withHeader("X-Request-ID", equalTo(REQUEST_ID))
                .withHeader("Content-Type", equalTo("application/json"))
                .withHeader("Authorization", absent()));
        assertThat(output).contains("UNAUTHORIZED").doesNotContain(TOKEN);
        assertThat(new AiProperties("http://ai", TOKEN, Duration.ofSeconds(1), Duration.ofSeconds(1)).toString())
                .doesNotContain(TOKEN);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 503})
    @DisplayName("D-PRD-25 500과 503이면 같은 요청 번호와 똑같은 본문으로 한 번만 다시 부른다")
    void retriesOnce(int status) {
        AI.stubFor(post(MILEAGE)
                .inScenario("retry")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(status))
                .willSetStateTo("again"));
        AI.stubFor(
                post(MILEAGE).inScenario("retry").whenScenarioStateIs("again").willReturn(okJson(MILEAGE_OK)));

        ApiReply<MileageValue> reply = api.mileage(request());
        assertThat(reply.failure()).isNull();
        assertThat(reply.attemptCount()).isEqualTo(2);
        List<LoggedRequest> sent = AI.findAll(postRequestedFor(urlEqualTo(MILEAGE)));
        assertThat(sent).hasSize(2);
        assertThat(sent.getFirst().getBody()).isEqualTo(sent.getLast().getBody());
        assertThat(sent.getFirst().getHeader("X-Request-ID"))
                .isEqualTo(sent.getLast().getHeader("X-Request-ID"));
    }

    @ParameterizedTest
    @CsvSource({"400, 1", "403, 1", "404, 1", "409, 1", "422, 1", "302, 1", "500, 2", "503, 2"})
    @DisplayName("API 3.3 오류마다 다시 부를지 정하고, 끝내 실패하면 API_ERROR다")
    void fails(int status, int attempts) {
        AI.stubFor(post(MILEAGE).willReturn(aResponse().withStatus(status).withHeader("Location", READY)));
        ApiReply<MileageValue> reply = api.mileage(request());
        assertThat(reply.failure()).isEqualTo(CallReason.API_ERROR);
        assertThat(reply.attemptCount()).isEqualTo(attempts);
        assertThat(reply.answers()).isEmpty();
        AI.verify(attempts, postRequestedFor(urlEqualTo(MILEAGE)));
    }

    @Test
    @DisplayName("F-PRD-05 E1 답이 없으면 한 번 다시 부르고 API_TIMEOUT, 연결이 안 되거나 끊기면 API_ERROR다")
    void separatesTimeout() {
        PredictionApiPort impatient = client(Duration.ofMillis(300), "http://localhost:" + AI.getPort());
        AI.stubFor(post(MILEAGE).willReturn(okJson(MILEAGE_OK).withFixedDelay(1500)));
        assertThat(impatient.mileage(request()).failure()).isEqualTo(CallReason.API_TIMEOUT);
        AI.verify(2, postRequestedFor(urlEqualTo(MILEAGE)));

        AI.stubFor(post(MILEAGE).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        assertThat(api.mileage(request()).failure()).isEqualTo(CallReason.API_ERROR);

        ApiReply<MileageValue> refused =
                client(Duration.ofSeconds(1), "http://localhost:1").mileage(request());
        assertThat(refused.failure()).isEqualTo(CallReason.API_ERROR);
        assertThat(refused.attemptCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("F-PRD-05 E1 머리말과 본문 일부만 오고 멈춰도 응답 대기 시간에 끊고 API_TIMEOUT으로 남긴다")
    void timesOutOnStalledBody() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try (ServerSocket server = new ServerSocket(0)) {
            Thread.ofVirtual().start(() -> stall(server, calls));
            ApiReply<MileageValue> reply = client(Duration.ofMillis(500), "http://localhost:" + server.getLocalPort())
                    .mileage(request());
            assertThat(reply.failure()).isEqualTo(CallReason.API_TIMEOUT);
            assertThat(reply.attemptCount()).isEqualTo(2);
            assertThat(calls).hasValue(2);
        }
    }

    /** 요청을 다 읽고 본문의 앞부분만 보낸 뒤 연결을 잡고 있는다. */
    @SuppressWarnings("resource")
    private static void stall(ServerSocket server, AtomicInteger calls) {
        try {
            while (true) {
                Socket socket = server.accept();
                calls.incrementAndGet();
                socket.getOutputStream()
                        .write(
                                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 1000\r\n\r\n{\"tenantId\""
                                        .getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().flush();
            }
        } catch (IOException e) {
            // 시험이 끝나 서버를 닫았다
        }
    }

    @Test
    @DisplayName("API 3.3 마일리지 응답을 읽는다. 값이 비거나 음수여도 형식은 맞으므로 그대로 넘긴다")
    void readsMileage() {
        mileageAnswers(MILEAGE_OK);
        assertThat(api.mileage(request()).answers())
                .containsExactly(new StationAnswer<>(STATION, true, null, "M", "m-1", new MileageValue(100, 0), null));
        mileageAnswers(response(row(result("mileage", "{\"rentalMileage\":-1}"))));
        assertThat(api.mileage(request()).answers().getFirst().value()).isEqualTo(new MileageValue(-1, null));
    }

    @Test
    @DisplayName("API 3.3 수요 예측은 세 구간의 소수를 그대로 읽는다")
    void readsForecast() {
        AI.stubFor(post(FORECAST).willReturn(okJson(response(row(result("forecast", """
                {"30":{"rental":1.25,"return":0.5,"inventory":2.25},"60":{"rental":2,"return":1,"inventory":2},
                 "120":{"rental":7.5,"return":1,"inventory":-3.5}}"""))))));
        ForecastValue value = api.forecast(request()).answers().getFirst().value();
        assertThat(value.horizons()).containsOnlyKeys(30, 60, 120);
        assertThat(value.horizons().get(30).giveback()).isEqualByComparingTo("0.5");
        assertThat(value.horizons().get(120).inventory()).isEqualByComparingTo(new BigDecimal("-3.5"));
    }

    @Test
    @DisplayName("API 3.3 보류한 트럭 목표와 함께 온 재고 기준(truckPlan)을 읽는다")
    void readsTruckPlan() {
        AI.stubFor(post(TRUCK).willReturn(okJson(response(row("""
                "truckPlan":{"planId":"plan-20261228-0800","planFrom":"2026-12-28T08:00:00+09:00",
                  "planUntil":"2026-12-28T10:00:00+09:00","minInventory":3,"targetInventory":6,"maxInventory":12},
                "truck":{"available":false,"reason":"OPERATIONS_UNAVAILABLE","policy":null,"version":null,
                  "validFrom":"2026-12-28T08:00:00+09:00","validUntil":"2026-12-28T08:10:00+09:00","value":null}""")))));
        StationAnswer<TruckValue> answer = api.truck(request()).answers().getFirst();
        assertThat(answer.isAvailable()).isFalse();
        assertThat(answer.reason()).isEqualTo("OPERATIONS_UNAVAILABLE");
        assertThat(answer.value()).isNull();
        PlanAnswer plan = answer.plan();
        assertThat(plan.planId()).isEqualTo("plan-20261228-0800");
        assertThat(plan.validUntil()).isEqualTo(at("10:00:00"));
        assertThat(List.of(plan.minStock(), plan.optimalStock(), plan.maxStock()))
                .containsExactly(3, 6, 12);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "\"policySeq\":1250|\"policySeq\":1251",
                "\"policySeq\":1250|\"policySeq\":\"x\"",
                "\"tenantId\":\"001\"|\"tenantId\":\"002\"",
                "f4c7b1632106|f4c7b1632107",
                "bundle-001-01|bundle-001-02",
                "\"baseTime\":\"2026-12-28T08:30:00+09:00\"|\"baseTime\":\"2026-12-28T08:20:00+09:00\"",
                "\"cutoff\":\"2026-12-28T08:28:00+09:00\",|''",
                "\"available\":true|\"available\":null",
                "\"available\":true|\"available\":\"maybe\"",
                "\"validFrom\":\"2026-12-28T08:30:00+09:00\",|''",
                "\"version\":\"m-1\"|\"version\":\"12345678901234567890123456789012345678901\"",
                "\"mileage\":|\"forecast\":",
                "\"rentalMileage\":100|\"rentalMileage\":\"many\"",
                "\"version\":\"m-1\"|\"version\":1",
                "\"policySeq\":1250|\"policySeq\":1250.5",
                "\"stations\":[|\"rows\":[",
                "\"stations\":[|\"stations\":[null,",
            })
    @DisplayName("API 3.3 요청과 다른 값, 빠진 항목, 다른 타입이 하나라도 있으면 응답 전체가 BAD_RESPONSE다. 다시 부르지 않는다")
    void rejectsMalformed(String from, String to) {
        String body = MILEAGE_OK.replace(from, to);
        assertThat(body).isNotEqualTo(MILEAGE_OK);
        mileageAnswers(body);
        ApiReply<MileageValue> reply = api.mileage(request());
        assertThat(reply.failure()).isEqualTo(CallReason.BAD_RESPONSE);
        assertThat(reply.attemptCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "[]", "<html>"})
    @DisplayName("API 3.3 200이어도 JSON 본문이 아니면 BAD_RESPONSE다")
    void rejectsNonJson(String body) {
        mileageAnswers(body);
        assertThat(api.mileage(request()).failure()).isEqualTo(CallReason.BAD_RESPONSE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"100.5", "\"100\"", "true"})
    @DisplayName("API 3.3 정수 자리에 온 소수나 문자열은 고쳐 쓰지 않고 BAD_RESPONSE로 둔다")
    void rejectsCoercedNumbers(String amount) {
        mileageAnswers(MILEAGE_OK.replace("\"rentalMileage\":100", "\"rentalMileage\":" + amount));
        assertThat(api.mileage(request()).failure()).isEqualTo(CallReason.BAD_RESPONSE);
    }

    @Test
    @DisplayName("API 3.3 요청하지 않은 대여소의 행은 로그에 남긴다")
    void logsUnknownStation(CapturedOutput output) {
        mileageAnswers(MILEAGE_OK.replace("f4c7b1632001", "f4c7b1639999"));
        assertThat(api.mileage(request()).failure()).isNull();
        assertThat(output).contains("요청하지 않은 대여소").contains("f4c7b1639999");
    }

    @Test
    @DisplayName("D-PRD-40 준비되지 않았어도(503) 묶음 버전이 있으면 쓴다")
    void findsBundle() {
        AI.stubFor(get(READY)
                .willReturn(okJson(
                        "{\"ready\":true,\"missing\":[],\"bundleVersion\":\"bundle-001-01\",\"truckPolicy\":\"T\"}")));
        assertThat(api.findBundleVersion()).contains("bundle-001-01");
        AI.stubFor(get(READY)
                .willReturn(jsonResponse(
                        "{\"ready\":false,\"missing\":[\"mileage\"],\"bundleVersion\":\"bundle-001-02\",\"truckPolicy\":\"RULE\"}",
                        503)));
        assertThat(api.findBundleVersion()).contains("bundle-001-02");
        AI.verify(2, getRequestedFor(urlEqualTo(READY)).withHeader("X-Internal-Token", equalTo(TOKEN)));
    }

    @Test
    @DisplayName("F-PRD-05 E11 버전이 없거나 오류거나 답이 없으면 받지 못한 것이다")
    void findsNoBundle() {
        AI.stubFor(get(READY).willReturn(jsonResponse("{\"ready\":false,\"reason\":\"BUNDLE_UNAVAILABLE\"}", 503)));
        assertThat(api.findBundleVersion()).isEmpty();
        AI.stubFor(get(READY).willReturn(jsonResponse("{\"detail\":\"UNKNOWN_TENANT\"}", 404)));
        assertThat(api.findBundleVersion()).isEmpty();
        AI.stubFor(get(READY).willReturn(okJson("oops")));
        assertThat(api.findBundleVersion()).isEmpty();
        AI.stubFor(get(READY).willReturn(okJson("null")));
        assertThat(api.findBundleVersion()).isEmpty();
        assertThat(client(Duration.ofSeconds(1), "http://localhost:1").findBundleVersion())
                .isEmpty();
    }
}
