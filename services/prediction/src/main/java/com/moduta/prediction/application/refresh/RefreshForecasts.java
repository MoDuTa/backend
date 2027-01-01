package com.moduta.prediction.application.refresh;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantStatusCopy;
import com.moduta.prediction.application.port.ApiReply;
import com.moduta.prediction.application.port.EventBacklogPort;
import com.moduta.prediction.application.port.PredictionApiPort;
import com.moduta.prediction.application.port.PredictionRequest;
import com.moduta.prediction.application.port.WaitPort;
import com.moduta.prediction.domain.copy.StationCopyRepository;
import com.moduta.prediction.domain.copy.TargetStation;
import com.moduta.prediction.domain.copy.TenantSnapshotRepository;
import com.moduta.prediction.domain.ops.ReceivedOps;
import com.moduta.prediction.domain.refresh.ApiType;
import com.moduta.prediction.domain.refresh.CallReason;
import com.moduta.prediction.domain.refresh.EventBacklog;
import com.moduta.prediction.domain.refresh.Omission;
import com.moduta.prediction.domain.refresh.OmissionReason;
import com.moduta.prediction.domain.refresh.PredictionApiStateRepository;
import com.moduta.prediction.domain.refresh.PredictionStateRepository;
import com.moduta.prediction.domain.refresh.RefreshCallRepository;
import com.moduta.prediction.domain.refresh.RefreshInput;
import com.moduta.prediction.domain.refresh.RefreshOmissionRepository;
import com.moduta.prediction.domain.refresh.RefreshRunRepository;
import com.moduta.prediction.domain.refresh.RefreshTiming;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-PRD-05 예측 갱신. 10분마다 모아 둔 기록으로 AI의 예측 API 셋을 함께 부르고, 결과를 API마다 따로 저장해 이벤트로 보낸다.
 *
 * <p>회차를 먼저 잡은 pod만 진행한다. 바깥을 부르거나 기다리는 동안 트랜잭션을 잡지 않고, 결과는 호출이 아직 '진행 중'일 때만 저장한다. 그래서 다음 회차가 닫은
 * 호출의 늦은 응답은 버려진다(D-PRD-18).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshForecasts {

    private final RefreshTiming timing;
    private final TenantSnapshotRepository tenants;
    private final StationCopyRepository stations;
    private final RefreshRunRepository runs;
    private final RefreshCallRepository calls;
    private final RefreshOmissionRepository omissions;
    private final PredictionStateRepository state;
    private final PredictionApiStateRepository apiStates;
    private final ReceiveOpsStatus receiveOpsStatus;
    private final RefreshInputBuilder inputBuilder;
    private final CallFinisher finisher;
    private final ForecastResults forecastResults;
    private final MileageResults mileageResults;
    private final TruckResults truckResults;
    private final RecordForecastErrors recordForecastErrors;
    private final PredictionApiPort predictionApi;
    private final EventBacklogPort eventBacklog;
    private final WaitPort waitPort;
    private final ParallelTasks parallelTasks;
    private final TransactionTemplate transaction;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;

    public void execute() {
        OffsetDateTime startedAt = now();
        OffsetDateTime baseAt = timing.baseAt(startedAt);
        boolean isTarget = isTarget();
        if (!claim(baseAt, startedAt, isTarget)) {
            log.info("다른 pod가 이미 잡은 회차입니다: {}", baseAt);
            return;
        }
        finisher.closeBefore(baseAt);
        if (!isTarget) {
            log.info("지자체 상태가 예측 갱신 대상이 아니라 건너뜁니다: {}", baseAt);
            return;
        }
        EventBacklog backlog = tryRefresh(baseAt);
        recordForecastErrors.execute(baseAt, backlog == null ? checkBacklog(baseAt) : backlog);
    }

    /** 뜻밖의 오류로 끝나도 지난 예측의 오차는 남긴다. 끝나지 않은 호출은 다음 회차가 닫는다. */
    private @Nullable EventBacklog tryRefresh(OffsetDateTime baseAt) {
        try {
            return refresh(baseAt);
        } catch (RuntimeException e) {
            log.error("예측 갱신을 끝내지 못했습니다. 다음 회차가 닫습니다: {}", baseAt, e);
            return null;
        }
    }

    /** 활성이나 운영 중지인 지자체만 갱신한다(R-PRD-01). 상태를 아직 모르면 하지 않는다. */
    private boolean isTarget() {
        return tenants.find()
                .map(TenantStatusCopy::current)
                .map(AppliedTenantStatus::flags)
                .orElse(false);
    }

    /** 2단계에서 함께 받는 둘. 하나를 받지 못해도 다른 하나는 쓴다. */
    private static final class Preparation {
        private ReceivedOps ops = ReceivedOps.none();
        private Optional<String> bundleVersion = Optional.empty();
    }

    /** 회차와 세 호출을 진행 중으로 잡는다. 거짓이면 다른 pod가 이미 잡았다. */
    private boolean claim(OffsetDateTime baseAt, OffsetDateTime startedAt, boolean isTarget) {
        return Objects.requireNonNull(transaction.execute(status -> {
            state.insertIfAbsent(startedAt);
            apiStates.insertAbsent();
            if (!isTarget) {
                return runs.insertSkippedIfAbsent(baseAt, startedAt) == 1;
            }
            if (runs.insertIfAbsent(baseAt, startedAt) == 0) {
                return false;
            }
            calls.insertRunning(baseAt);
            return true;
        }));
    }

    /** 2~6단계. 마지막으로 본 소비 위치를 돌려준다. 보지 않고 끝났으면 null이다. */
    private @Nullable EventBacklog refresh(OffsetDateTime baseAt) {
        Preparation prepared = new Preparation();
        parallelTasks.run(List.of(
                () -> prepared.ops = receiveOpsStatus.execute(baseAt),
                () -> prepared.bundleVersion = predictionApi.findBundleVersion()));

        waitPort.until(timing.callAt(baseAt));
        List<TargetStation> targets = stations.findTargets();
        if (targets.isEmpty()) {
            finisher.succeedWithoutTarget(baseAt);
            return null;
        }
        List<Omission> withoutCenter = targets.stream()
                .filter(target -> target.centerId() == null)
                .map(target -> Omission.ofStation(OmissionReason.NO_CENTER, null, target.stationId()))
                .toList();
        if (withoutCenter.size() == targets.size()) {
            transaction.executeWithoutResult(status -> {
                runs.saveInput(baseAt, timing.snapshotAt(baseAt), 0, withoutCenter.size(), 0, false);
                omissions.saveInput(baseAt, withoutCenter);
            });
            finisher.failAll(baseAt, CallReason.NO_CENTER);
            return null;
        }

        EventBacklog backlog = awaitBacklog(baseAt);
        if (backlog.isStockLagged()) {
            log.warn("재고 이벤트가 밀렸거나 확인하지 못해 예측 API를 부르지 않습니다: {}", baseAt);
            finisher.failAll(baseAt, CallReason.STOCK_LAGGED);
            return backlog;
        }
        Optional<String> bundleVersion = prepared.bundleVersion.or(predictionApi::findBundleVersion);
        if (bundleVersion.isEmpty()) {
            finisher.failAll(baseAt, CallReason.NO_BUNDLE);
            return backlog;
        }
        RefreshInput input = inputBuilder.build(baseAt, targets, prepared.ops, backlog.isUsageLagged());
        call(input, targets, assignRequests(input, bundleVersion.get(), withoutCenter, prepared.ops));
        return backlog;
    }

    /** 밀린 이벤트를 따라잡을 때까지 20초(안) 동안 5초(안)마다 다시 본다(E13). */
    private EventBacklog awaitBacklog(OffsetDateTime baseAt) {
        OffsetDateTime checkedAt = now();
        OffsetDateTime deadline = checkedAt.plus(timing.backlogWait());
        EventBacklog backlog = checkBacklog(baseAt);
        while (!backlog.isDone()) {
            checkedAt = checkedAt.plus(timing.backlogInterval());
            if (checkedAt.isAfter(deadline)) {
                break;
            }
            waitPort.until(checkedAt);
            backlog = checkBacklog(baseAt);
        }
        return backlog;
    }

    private EventBacklog checkBacklog(OffsetDateTime baseAt) {
        return eventBacklog.check(timing.snapshotAt(baseAt), timing.backlogLimit(baseAt));
    }

    /** 요청 번호와 정책 순번을 API마다 발급하고, 입력에서 뺀 것과 건수를 남긴다. */
    private Map<ApiType, PredictionRequest> assignRequests(
            RefreshInput input, String bundleVersion, List<Omission> withoutCenter, ReceivedOps ops) {
        List<Omission> withoutOps = input.centers().stream()
                .filter(center -> center.ops() == null)
                .map(center -> Omission.ofCenter(
                        ops.staleCenterIds().contains(center.centerId())
                                ? OmissionReason.STALE_OPS
                                : OmissionReason.NO_OPS,
                        center.centerId()))
                .toList();
        return Objects.requireNonNull(transaction.execute(status -> {
            OffsetDateTime baseAt = input.baseAt();
            runs.saveInput(
                    baseAt,
                    input.snapshotAt(),
                    input.stations().size(),
                    withoutCenter.size(),
                    withoutOps.size(),
                    input.isUsageLagged());
            omissions.saveInput(baseAt, withoutCenter);
            omissions.saveInput(baseAt, withoutOps);
            Map<ApiType, PredictionRequest> requests = new EnumMap<>(ApiType.class);
            for (ApiType api : ApiType.values()) {
                PredictionRequest request =
                        new PredictionRequest(numbers.next(), apiStates.nextPolicySeq(api), bundleVersion, input);
                int assigned = calls.assignRequestIfRunning(
                        baseAt,
                        api,
                        request.requestId(),
                        request.policySeq(),
                        bundleVersion,
                        api == ApiType.TRUCK ? input.requestType() : null);
                if (assigned == 0) {
                    throw new IllegalStateException("다음 회차가 이미 닫은 호출이라 예측 API를 부르지 않습니다: " + baseAt);
                }
                requests.put(api, request);
            }
            return requests;
        }));
    }

    private void call(RefreshInput input, List<TargetStation> targets, Map<ApiType, PredictionRequest> requests) {
        List<String> targetIds = targets.stream().map(TargetStation::stationId).toList();
        PredictionRequest forecast = Objects.requireNonNull(requests.get(ApiType.FORECAST));
        PredictionRequest mileage = Objects.requireNonNull(requests.get(ApiType.MILEAGE));
        PredictionRequest truck = Objects.requireNonNull(requests.get(ApiType.TRUCK));
        parallelTasks.run(List.of(
                () -> call(
                        input.baseAt(),
                        ApiType.FORECAST,
                        predictionApi.forecast(forecast),
                        reply -> forecastResults.check(forecast, reply)),
                () -> call(
                        input.baseAt(),
                        ApiType.MILEAGE,
                        predictionApi.mileage(mileage),
                        reply -> mileageResults.check(mileage, targetIds, reply)),
                () -> call(
                        input.baseAt(),
                        ApiType.TRUCK,
                        predictionApi.truck(truck),
                        reply -> truckResults.check(truck, reply))));
    }

    /** 받은 응답 하나를 끝낸다. 저장할 것이 있으면 예측 기준 시각까지 기다린다. */
    private <V> void call(
            OffsetDateTime baseAt, ApiType api, ApiReply<V> reply, Function<ApiReply<V>, CheckedResult> check) {
        OffsetDateTime receivedAt = now();
        CallReason failure = reply.failure();
        if (failure != null) {
            finisher.fail(baseAt, api, failure, reply);
        } else {
            CheckedResult result = check.apply(reply);
            if (!result.isEmpty()) {
                waitPort.until(baseAt);
            }
            finisher.save(baseAt, api, receivedAt, reply, result);
        }
        finisher.closeRun(baseAt);
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
