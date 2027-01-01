package com.moduta.prediction.infra.client.ai;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.prediction.application.port.ApiReply;
import com.moduta.prediction.application.port.PredictionApiPort;
import com.moduta.prediction.application.port.PredictionRequest;
import com.moduta.prediction.domain.refresh.CallReason;
import com.moduta.prediction.domain.refresh.StationAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.ForecastValue;
import com.moduta.prediction.domain.refresh.StationAnswer.MileageValue;
import com.moduta.prediction.domain.refresh.StationAnswer.TruckValue;
import com.moduta.prediction.domain.refresh.StationInput;
import com.moduta.prediction.infra.client.ai.dto.PredictionClientRequest;
import com.moduta.prediction.infra.client.ai.dto.PredictionClientResponse;
import com.moduta.prediction.infra.client.ai.dto.ReadyClientResponse;
import java.io.IOException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

/**
 * AI팀의 예측 API(API 명세서 3.3). 같은 회차에서는 같은 본문으로 한 번만 다시 부른다(D-PRD-25).
 *
 * <p>우리 내부 토큰을 보내지 않도록 공통 클라이언트를 쓰지 않는다(D-PRD-32).
 */
@Slf4j
public class PredictionApiAdapter implements PredictionApiPort {

    private static final int MAX_ATTEMPTS = 2;
    /** 다시 부르면 달라질 수 있는 오류. 그 밖의 오류는 같은 본문이면 결과가 같다 */
    private static final Set<Integer> RETRYABLE_STATUSES = Set.of(500, 503);

    private static final int MAX_BUNDLE_LENGTH = 40;

    private final RestClient predictClient;
    private final RestClient readyClient;
    private final Duration timeout;
    private final String tenantId;
    private final BusinessNumbers numbers;
    private final JsonMapper json;
    /** 예측 API의 응답을 읽는다. 타입이 다른 값을 고쳐 읽지 않는다. */
    private final JsonMapper strictJson;

    /**
     * 주소와 인증 헤더, 응답 대기 시간을 넣어 둔 클라이언트를 받는다.
     *
     * @param predictClient 예측 API 셋을 부르는 클라이언트
     * @param readyClient 준비 상태를 묻는 클라이언트. 더 짧게 기다린다
     * @param timeout {@code predictClient}의 응답 대기 시간
     */
    public PredictionApiAdapter(
            RestClient predictClient,
            RestClient readyClient,
            Duration timeout,
            String tenantId,
            BusinessNumbers numbers,
            JsonMapper json) {
        this.predictClient = predictClient;
        this.readyClient = readyClient;
        this.timeout = timeout;
        this.tenantId = tenantId;
        this.numbers = numbers;
        this.json = json;
        this.strictJson = strict(json);
    }

    /** 그대로 두면 금액 100.5나 "100"을 100으로 읽는다. 명세는 타입이 다르면 응답 전체를 쓰지 않는다. */
    private static JsonMapper strict(JsonMapper json) {
        return json.rebuild()
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .withCoercionConfig(
                        LogicalType.Textual,
                        config -> config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                .build();
    }

    @Override
    public Optional<String> findBundleVersion() {
        try {
            Exchange exchange = readyClient
                    .get()
                    .uri("/readyz/{tenantId}", tenantId)
                    .header("X-Request-ID", numbers.next())
                    .exchange((request, response) ->
                            new Exchange(response.getStatusCode().value(), text(response)));
            if (exchange.status() != 200 && exchange.status() != 503) {
                log.warn("AI 서버의 준비 상태를 받지 못했습니다: HTTP {}", exchange.status());
                return Optional.empty();
            }
            ReadyClientResponse ready = json.readValue(exchange.body(), ReadyClientResponse.class);
            if (ready == null) {
                log.warn("AI 서버의 준비 상태가 비었습니다: HTTP {}", exchange.status());
                return Optional.empty();
            }
            log.info(
                    "AI 서버의 준비 상태: ready={} missing={} truckPolicy={} bundleVersion={} reason={}",
                    ready.getReady(),
                    ready.getMissing(),
                    ready.getTruckPolicy(),
                    ready.getBundleVersion(),
                    ready.getReason());
            return Optional.ofNullable(ready.getBundleVersion())
                    .filter(version -> !version.isBlank() && version.length() <= MAX_BUNDLE_LENGTH);
        } catch (ResourceAccessException | JacksonException e) {
            log.warn("AI 서버의 준비 상태를 받지 못했습니다: {}", e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public ApiReply<ForecastValue> forecast(PredictionRequest request) {
        return call(
                "forecast",
                request,
                PredictionRequestBody.of(tenantId, request),
                response -> PredictionResponseReader.forecasts(tenantId, request, response));
    }

    @Override
    public ApiReply<MileageValue> mileage(PredictionRequest request) {
        return call(
                "mileage",
                request,
                PredictionRequestBody.of(tenantId, request),
                response -> PredictionResponseReader.mileages(tenantId, request, response));
    }

    @Override
    public ApiReply<TruckValue> truck(PredictionRequest request) {
        return call(
                "truck",
                request,
                PredictionRequestBody.ofTruck(tenantId, request),
                response -> PredictionResponseReader.trucks(tenantId, request, response));
    }

    private <V> ApiReply<V> call(
            String api,
            PredictionRequest request,
            PredictionClientRequest body,
            Function<PredictionClientResponse, List<StationAnswer<V>>> read) {
        byte[] bytes = json.writeValueAsBytes(body);
        int attempt = 1;
        while (true) {
            long startedAt = System.nanoTime();
            Attempt result = send(api, request.requestId(), bytes);
            int responseMs = Math.toIntExact((System.nanoTime() - startedAt) / 1_000_000);
            String answer = result.body();
            if (answer != null) {
                return read(api, request, attempt, responseMs, answer, read);
            }
            log.warn("예측 API가 실패했습니다: {} {}번째 {}", api, attempt, result.detail());
            if (!result.isRetryable() || attempt == MAX_ATTEMPTS) {
                return new ApiReply<>(attempt, responseMs, List.of(), result.failure());
            }
            attempt++;
        }
    }

    private <V> ApiReply<V> read(
            String api,
            PredictionRequest request,
            int attempt,
            int responseMs,
            String answer,
            Function<PredictionClientResponse, List<StationAnswer<V>>> read) {
        try {
            PredictionClientResponse response = strictJson.readValue(answer, PredictionClientResponse.class);
            if (response == null) {
                throw new IllegalArgumentException("본문이 null입니다");
            }
            List<StationAnswer<V>> answers = read.apply(response);
            log.info("예측 API가 답했습니다: {} {}ms cutoff={}", api, responseMs, response.getCutoff());
            logUnknown(api, request, answers);
            return new ApiReply<>(attempt, responseMs, answers, null);
        } catch (JacksonException | IllegalArgumentException e) {
            log.warn("예측 API의 응답 형식이 맞지 않습니다: {} {}", api, e.getMessage());
            return new ApiReply<>(attempt, responseMs, List.of(), CallReason.BAD_RESPONSE);
        }
    }

    /** 요청하지 않은 대여소의 줄은 쓰지 않고 로그에만 남긴다. */
    private static <V> void logUnknown(String api, PredictionRequest request, List<StationAnswer<V>> answers) {
        Set<String> requested =
                request.input().stations().stream().map(StationInput::stationId).collect(Collectors.toSet());
        List<String> unknown = answers.stream()
                .map(StationAnswer::stationId)
                .filter(id -> !requested.contains(id))
                .toList();
        if (!unknown.isEmpty()) {
            log.warn("예측 API가 요청하지 않은 대여소를 답해 쓰지 않습니다: {} {}", api, unknown);
        }
    }

    private Attempt send(String api, String requestId, byte[] body) {
        long startedAt = System.nanoTime();
        try {
            Exchange exchange = predictClient
                    .post()
                    .uri("/api/v2/tenants/{tenantId}/{api}", tenantId, api)
                    .header("X-Request-ID", requestId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                    .body(body)
                    .exchange((request, response) ->
                            new Exchange(response.getStatusCode().value(), text(response)));
            if (exchange.status() == 200) {
                return Attempt.answered(exchange.body());
            }
            return Attempt.failed(
                    CallReason.API_ERROR,
                    RETRYABLE_STATUSES.contains(exchange.status()),
                    "HTTP " + exchange.status() + " " + errorDetail(exchange.body()));
        } catch (ResourceAccessException e) {
            if (Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("예측 API를 부르다가 멈췄습니다", e);
            }
            return Attempt.failed(
                    isTimeout(e, startedAt) ? CallReason.API_TIMEOUT : CallReason.API_ERROR, true, e.getMessage());
        }
    }

    /** 연결하지 못한 것은 네트워크 오류이고, 연결한 뒤 답이 없는 것만 무응답이다. 본문을 받다가 시간이 지나면 시간 초과가 아니라 '닫힘' 예외가 온다. */
    private boolean isTimeout(ResourceAccessException e, long startedAt) {
        Throwable cause = e.getCause();
        if (cause instanceof HttpConnectTimeoutException) {
            return false;
        }
        return cause instanceof HttpTimeoutException || System.nanoTime() - startedAt >= timeout.toNanos();
    }

    /** AI 서버의 오류 코드({@code {"detail": 코드}}). 형식이 다르면 비운다. */
    private String errorDetail(String body) {
        try {
            return json.readTree(body).path("detail").toString();
        } catch (JacksonException e) {
            return "";
        }
    }

    /** 본문을 다 받을 때까지 읽는다. 응답 대기 시간은 여기까지 센다. */
    private static String text(ClientHttpResponse response) throws IOException {
        return new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private record Exchange(int status, String body) {}

    /**
     * 한 번 부른 결과
     *
     * @param body 200의 본문. 실패했으면 null
     * @param failure 실패 사유. 성공했으면 null
     */
    private record Attempt(
            @Nullable String body,
            @Nullable CallReason failure,
            boolean isRetryable,
            @Nullable String detail) {

        static Attempt answered(String body) {
            return new Attempt(body, null, false, null);
        }

        static Attempt failed(CallReason failure, boolean isRetryable, @Nullable String detail) {
            return new Attempt(null, failure, isRetryable, detail);
        }
    }
}
