package com.moduta.prediction;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.prediction.application.copy.ApplyTenantStatus;
import com.moduta.prediction.application.port.ApiReply;
import com.moduta.prediction.application.port.EventBacklogPort;
import com.moduta.prediction.application.port.FieldOpsPort;
import com.moduta.prediction.application.port.PredictionApiPort;
import com.moduta.prediction.application.port.PredictionRequest;
import com.moduta.prediction.application.port.WaitPort;
import com.moduta.prediction.application.refresh.RefreshForecasts;
import com.moduta.prediction.domain.ops.OpsCenterReport;
import com.moduta.prediction.domain.refresh.ApiType;
import com.moduta.prediction.domain.refresh.CallReason;
import com.moduta.prediction.domain.refresh.EventBacklog;
import com.moduta.prediction.domain.refresh.EventBacklog.State;
import com.moduta.prediction.domain.refresh.RefreshInput;
import com.moduta.prediction.domain.refresh.RequestType;
import com.moduta.prediction.domain.refresh.StationAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.ForecastValue;
import com.moduta.prediction.domain.refresh.StationAnswer.HorizonValue;
import com.moduta.prediction.domain.refresh.StationAnswer.MileageValue;
import com.moduta.prediction.domain.refresh.StationAnswer.PlanAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.TruckValue;
import com.moduta.prediction.domain.refresh.StationInput;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 예측 갱신의 시험이 함께 쓰는 자료와 가짜 상대. 센터 C1에 S1·S2, C2에 S3이 있고 거치대는 20개다.
 *
 * <p>AI는 요청한 대여소마다 정상 결과를 답한다. 시험이 {@link #forecasts}, {@link #mileages}, {@link #trucks}를 바꿔 다른 답을 만든다.
 */
@TestComponent
public class RefreshScenario {

    public static final String S1 = "001-S1";
    public static final String S2 = "001-S2";
    public static final String S3 = "001-S3";
    public static final String BUNDLE = "bundle-001-01";

    private final JdbcClient jdbc;
    private final MovableClock clock;
    private final FieldOpsPort fieldOps;
    private final PredictionApiPort api;
    private final EventBacklogPort backlog;
    private final WaitPort wait;
    private final RefreshForecasts refreshForecasts;
    private final ApplyTenantStatus applyTenantStatus;

    /** 회차마다 보낸 요청. 가장 최근 것만 남는다 */
    public final Map<ApiType, PredictionRequest> requests = new ConcurrentHashMap<>();

    public Function<PredictionRequest, ApiReply<ForecastValue>> forecasts = request -> reply();
    public Function<PredictionRequest, ApiReply<MileageValue>> mileages = request -> reply();
    public Function<PredictionRequest, ApiReply<TruckValue>> trucks = request -> reply();

    RefreshScenario(
            JdbcClient jdbc,
            MovableClock clock,
            FieldOpsPort fieldOps,
            PredictionApiPort api,
            EventBacklogPort backlog,
            WaitPort wait,
            RefreshForecasts refreshForecasts,
            ApplyTenantStatus applyTenantStatus) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.fieldOps = fieldOps;
        this.api = api;
        this.backlog = backlog;
        this.wait = wait;
        this.refreshForecasts = refreshForecasts;
        this.applyTenantStatus = applyTenantStatus;
    }

    /** 모든 것이 정상인 처음 상태로 둔다. */
    public void reset() {
        requests.clear();
        forecasts = request -> forecastsOf(request, station -> forecast(station.stationId(), "3", "1", "8"));
        mileages = request -> mileagesOf(request, station -> mileage(station.stationId(), 100, 0));
        trucks = request -> trucksOf(request, RefreshScenario::truck);
        applyTenantStatus.execute(PredictionTestConfig.tenant(1, "ACTIVE"));
        run("INSERT INTO prediction_state (singleton_id, collect_started_at) VALUES (1, '2026-12-28T00:00:00+09:00')");
        station(S1, "C1");
        station(S2, "C1");
        station(S3, "C2");
        opsAnswers(() -> List.of(center("C1", now(), S1, S2), center("C2", now(), S3)));
        backlog(new EventBacklog(State.DONE, State.DONE));
        when(api.findBundleVersion()).thenReturn(Optional.of(BUNDLE));
        when(api.forecast(any())).thenAnswer(call -> {
            requests.put(ApiType.FORECAST, call.getArgument(0));
            return forecasts.apply(call.getArgument(0));
        });
        when(api.mileage(any())).thenAnswer(call -> {
            requests.put(ApiType.MILEAGE, call.getArgument(0));
            return mileages.apply(call.getArgument(0));
        });
        when(api.truck(any())).thenAnswer(call -> {
            requests.put(ApiType.TRUCK, call.getArgument(0));
            return trucks.apply(call.getArgument(0));
        });
        doAnswer(call -> {
                    passUntil(call.getArgument(0));
                    return null;
                })
                .when(wait)
                .until(any());
    }

    /** 기다리는 대신 시계를 옮긴다. 뒤로는 옮기지 않는다. */
    public synchronized void passUntil(OffsetDateTime time) {
        if (clock.instant().isBefore(time.toInstant())) {
            clock.moveTo(time.toZonedDateTime());
        }
    }

    /** {@code "08:30"} 회차를 2분 30초 전에 시작한다. */
    public void refresh(String base) {
        clock.moveTo(at(base).minusSeconds(150).toZonedDateTime());
        refreshForecasts.execute();
    }

    public static OffsetDateTime at(String time) {
        return OffsetDateTime.parse("2026-12-29T" + time + (time.length() == 5 ? ":00" : "") + "+09:00");
    }

    public OffsetDateTime now() {
        return clock.instant().atOffset(ZoneOffset.UTC);
    }

    public RefreshInput input() {
        return requests.get(ApiType.TRUCK).input();
    }

    public void station(String stationId, @Nullable String centerId) {
        jdbc.sql("""
                INSERT INTO station_copy
                    (station_id, station_name, changed_at, latitude, longitude, rack_count, status, station_version,
                     center_id)
                VALUES (:id, :id, '2026-12-01T00:00:00+09:00', 37.5, 127.0, 20, 'OPERATING', 1, :centerId)
                """).param("id", stationId).param("centerId", centerId).update();
    }

    /** 지금 바뀐 최신 재고 */
    public void stock(String stationId, int stockCount) {
        jdbc.sql("""
                INSERT INTO station_stock (station_id, stock_seq, stock_count, changed_at)
                VALUES (:id, 1, :count, :now)
                ON CONFLICT (station_id) DO UPDATE
                SET stock_seq = station_stock.stock_seq + 1, stock_count = EXCLUDED.stock_count,
                    changed_at = EXCLUDED.changed_at
                """)
                .param("id", stationId)
                .param("count", stockCount)
                .param("now", now())
                .update();
    }

    public void opsAnswers(Supplier<List<@Nullable OpsCenterReport>> centers) {
        when(fieldOps.getCenters()).thenAnswer(call -> centers.get());
    }

    public void backlog(EventBacklog first, EventBacklog... next) {
        when(backlog.check(any(), any())).thenReturn(first, next);
    }

    public void run(String sql) {
        jdbc.sql(sql).update();
    }

    public static OpsCenterReport center(String centerId, @Nullable OffsetDateTime statusAt, String... stationIds) {
        List<OpsCenterReport.Station> stations = new ArrayList<>();
        for (String id : stationIds) {
            stations.add(work(id, 0, 0));
        }
        return new OpsCenterReport(centerId, statusAt, 42L, 3, 1, 12, 2, 31, stations);
    }

    public static OpsCenterReport.Station work(String stationId, int deployQty, int collectQty) {
        return new OpsCenterReport.Station(stationId, deployQty, collectQty, false, false, null);
    }

    public static <V> ApiReply<V> failed(CallReason reason) {
        return new ApiReply<>(reason == CallReason.BAD_RESPONSE ? 1 : 2, 30, List.of(), reason);
    }

    @SafeVarargs
    public static <V> ApiReply<V> reply(StationAnswer<V>... answers) {
        return new ApiReply<>(1, 120, List.of(answers), null);
    }

    public static ApiReply<ForecastValue> forecastsOf(
            PredictionRequest request, Function<StationInput, StationAnswer<ForecastValue>> answer) {
        return new ApiReply<>(
                1, 120, request.input().stations().stream().map(answer).toList(), null);
    }

    public static ApiReply<MileageValue> mileagesOf(
            PredictionRequest request, Function<StationInput, StationAnswer<MileageValue>> answer) {
        return new ApiReply<>(
                1, 120, request.input().stations().stream().map(answer).toList(), null);
    }

    public static ApiReply<TruckValue> trucksOf(
            PredictionRequest request, BiFunction<PredictionRequest, StationInput, StationAnswer<TruckValue>> answer) {
        return new ApiReply<>(
                1,
                120,
                request.input().stations().stream()
                        .map(station -> answer.apply(request, station))
                        .toList(),
                null);
    }

    public static <V> StationAnswer<V> held(String stationId, @Nullable String reason) {
        return new StationAnswer<>(stationId, false, reason, null, null, null, null);
    }

    public static StationAnswer<ForecastValue> forecast(String stationId, String rent, String giveback, String stock) {
        HorizonValue value = new HorizonValue(new BigDecimal(rent), new BigDecimal(giveback), new BigDecimal(stock));
        return new StationAnswer<>(
                stationId,
                true,
                null,
                "TCN",
                "tcn-1",
                new ForecastValue(Map.of(30, value, 60, value, 120, value)),
                null);
    }

    public static StationAnswer<MileageValue> mileage(
            String stationId, @Nullable Integer rentAmount, @Nullable Integer returnAmount) {
        return new StationAnswer<>(stationId, true, null, "M", "m-1", new MileageValue(rentAmount, returnAmount), null);
    }

    /** 요청 종류에 맞는 정상 답. 전체 계획이면 센터마다 계획 하나를 준다. */
    public static StationAnswer<TruckValue> truck(PredictionRequest request, StationInput station) {
        RefreshInput input = request.input();
        if (input.requestType() == RequestType.FULL_PLAN) {
            String planId = planId(input.baseAt(), station.centerId());
            return target(station.stationId(), planId, "DELIVERY", 9, plan(planId, input.baseAt(), 5, 10, 18));
        }
        return input.centers().stream()
                .filter(center -> center.centerId().equals(station.centerId()))
                .map(center -> center.ops() == null || center.currentPlan() == null
                        ? RefreshScenario.<TruckValue>held(station.stationId(), "OPERATIONS_UNAVAILABLE")
                        : target(station.stationId(), center.currentPlan().planId(), "DELIVERY", 9, null))
                .findFirst()
                .orElseThrow();
    }

    public static String planId(OffsetDateTime baseAt, String centerId) {
        return "plan-" + centerId + "-" + baseAt.toInstant().getEpochSecond();
    }

    public static StationAnswer<TruckValue> target(
            String stationId, String planId, String action, @Nullable Integer stock, @Nullable PlanAnswer plan) {
        return new StationAnswer<>(stationId, true, null, "T", "t-1", new TruckValue(planId, action, stock, 50), plan);
    }

    public static StationAnswer<TruckValue> heldTarget(String stationId, @Nullable PlanAnswer plan) {
        return new StationAnswer<>(stationId, false, "OPERATIONS_UNAVAILABLE", null, null, null, plan);
    }

    /** 예측 기준 시각부터 다음 짝수 시 정각까지의 재고 기준 */
    public static PlanAnswer plan(String planId, OffsetDateTime baseAt, int min, int optimal, int max) {
        OffsetDateTime korean = baseAt.withOffsetSameInstant(ZoneOffset.ofHours(9));
        OffsetDateTime until = korean.truncatedTo(ChronoUnit.HOURS).plusHours(korean.getHour() % 2 == 0 ? 2 : 1);
        return new PlanAnswer(planId, korean, until, min, optimal, max);
    }
}
