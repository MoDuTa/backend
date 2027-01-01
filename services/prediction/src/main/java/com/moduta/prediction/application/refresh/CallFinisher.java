package com.moduta.prediction.application.refresh;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.prediction.application.port.ApiReply;
import com.moduta.prediction.application.port.OpsAlertPort;
import com.moduta.prediction.domain.refresh.AlertedCall;
import com.moduta.prediction.domain.refresh.ApiType;
import com.moduta.prediction.domain.refresh.CallAlert;
import com.moduta.prediction.domain.refresh.CallCounts;
import com.moduta.prediction.domain.refresh.CallOutcome;
import com.moduta.prediction.domain.refresh.CallReason;
import com.moduta.prediction.domain.refresh.PolicyPeriod;
import com.moduta.prediction.domain.refresh.PredictionApiStateRepository;
import com.moduta.prediction.domain.refresh.PredictionStateRepository;
import com.moduta.prediction.domain.refresh.RefreshCallRepository;
import com.moduta.prediction.domain.refresh.RefreshHoldRepository;
import com.moduta.prediction.domain.refresh.RefreshOmissionRepository;
import com.moduta.prediction.domain.refresh.RefreshRunRepository;
import com.moduta.prediction.domain.refresh.RefreshTiming;
import com.moduta.prediction.domain.refresh.RequestType;
import com.moduta.prediction.domain.refresh.StateChange;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 진행 중인 호출과 회차를 끝낸다(ERD 3.9·3.23).
 *
 * <p>호출의 줄을 먼저 잠그고 '진행 중'일 때만 끝내므로, 늦은 응답과 다음 회차의 닫기가 겹쳐도 하나만 남는다. 결과, 예측 상태, 이벤트는 그 트랜잭션에서 함께
 * 저장한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class CallFinisher {

    private final RefreshTiming timing;
    private final RefreshRunRepository runs;
    private final RefreshCallRepository calls;
    private final RefreshHoldRepository holds;
    private final RefreshOmissionRepository omissions;
    private final PredictionStateRepository state;
    private final PredictionApiStateRepository apiStates;
    private final OpsAlertPort opsAlert;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    /**
     * 확인한 응답을 저장하며 끝낸다. 적용할 구간이 남지 않았으면 저장하지 않고 미완료로 끝낸다.
     *
     * @param receivedAt 응답을 받은 시각. 예측 기준 시각보다 늦으면 저장하는 시각부터 유효하다(D-PRD-19)
     */
    void save(OffsetDateTime baseAt, ApiType api, OffsetDateTime receivedAt, ApiReply<?> reply, CheckedResult result) {
        transaction.executeWithoutResult(status -> {
            if (!calls.lockIfRunning(baseAt, api)) {
                log.warn("다음 회차가 이미 닫은 호출이라 응답을 버립니다: {} {}", baseAt, api);
                return;
            }
            OffsetDateTime now = now();
            OffsetDateTime validUntil = timing.validUntil(baseAt);
            if (!now.isBefore(validUntil)) {
                finish(
                        baseAt,
                        api,
                        CallOutcome.of(CallReason.ABANDONED, reply.attemptCount(), reply.responseMs()),
                        now);
                return;
            }
            OffsetDateTime validFrom = receivedAt.isAfter(baseAt) ? now : baseAt;
            CallCounts counts = result.save(new PolicyPeriod(baseAt, result.policySeq(), validFrom, validUntil));
            holds.save(baseAt, api, result.holds());
            omissions.saveResponse(baseAt, api, result.omissions());
            boolean isPartial = !result.omissions().isEmpty();
            CallOutcome outcome = counts.resultStationCount() == 0
                    ? CallOutcome.noResult(reply.attemptCount(), reply.responseMs(), isPartial, counts)
                    : CallOutcome.saved(reply.attemptCount(), reply.responseMs(), isPartial, counts);
            if (api == ApiType.MILEAGE && counts.resultStationCount() > 0) {
                outcome = outcome.withPolicyValidity(validFrom, validUntil);
            }
            finish(baseAt, api, outcome, now);
        });
    }

    /** 결과를 받지 못한 호출을 실패로 끝낸다. 예측 기준 시각을 기다리지 않는다. */
    void fail(OffsetDateTime baseAt, ApiType api, CallReason reason, ApiReply<?> reply) {
        finishAlone(baseAt, api, CallOutcome.of(reason, reply.attemptCount(), reply.responseMs()));
    }

    /** 예측 API를 부르지 않고 세 호출을 모두 실패로 끝낸다. */
    void failAll(OffsetDateTime baseAt, CallReason reason) {
        for (ApiType api : ApiType.values()) {
            finishAlone(baseAt, api, CallOutcome.of(reason, 0, null));
        }
        closeRun(baseAt);
    }

    /** 부를 대여소가 없으면 세 호출을 성공으로 끝낸다. 이벤트는 없다(E4). */
    void succeedWithoutTarget(OffsetDateTime baseAt) {
        failAll(baseAt, CallReason.NO_TARGET_STATION);
    }

    /** 끝나지 않은 앞 회차를 이른 것부터 닫는다. 하나를 닫지 못해도 이번 회차는 진행한다(E3). */
    void closeBefore(OffsetDateTime baseAt) {
        for (OffsetDateTime before : runs.findRunningBefore(baseAt)) {
            try {
                for (ApiType api : calls.findRunning(before)) {
                    log.warn("끝나지 않은 앞 회차의 호출을 미완료로 닫습니다: {} {}", before, api);
                    finishAlone(before, api, CallOutcome.of(CallReason.ABANDONED, 0, null));
                }
                closeRun(before);
            } catch (RuntimeException e) {
                log.error("앞 회차를 닫지 못했습니다. 다음 회차가 다시 닫습니다: {}", before, e);
            }
        }
    }

    /** 세 호출이 모두 끝났으면 회차를 닫고 경보를 종류마다 한 건으로 모아 요청한다. */
    void closeRun(OffsetDateTime baseAt) {
        transaction.executeWithoutResult(status -> {
            OffsetDateTime now = now();
            if (runs.finishIfCallsDone(baseAt, now) == 0) {
                return;
            }
            List<AlertedCall> alerted = calls.findAlerted(baseAt);
            for (CallAlert alert : CallAlert.values()) {
                List<AlertedCall> same =
                        alerted.stream().filter(call -> call.alert() == alert).toList();
                if (!same.isEmpty()) {
                    opsAlert.requestRefreshAlert(alert, baseAt, now, same);
                }
            }
        });
    }

    private void finishAlone(OffsetDateTime baseAt, ApiType api, CallOutcome outcome) {
        transaction.executeWithoutResult(status -> {
            if (calls.lockIfRunning(baseAt, api)) {
                finish(baseAt, api, outcome, now());
            }
        });
    }

    /** 줄을 잠근 호출을 끝내고 예측 상태를 바꾼다. */
    private void finish(OffsetDateTime baseAt, ApiType api, CallOutcome outcome, OffsetDateTime now) {
        calls.finishIfRunning(baseAt, api, outcome, now);
        StateChange change = outcome.isSuccess()
                ? apiStates.succeed(api, baseAt, now)
                : apiStates.fail(api, baseAt, timing.stopLimit(baseAt), now);
        calls.saveState(baseAt, api, change);
        if (api == ApiType.TRUCK && !outcome.isSuccess() && outcome.counts().standardStationCount() == 0) {
            requestFullPlanAgain(baseAt);
        }
        log.info("예측 갱신 호출을 끝냈습니다: {} {} {} {}", baseAt, api, outcome.reason(), outcome.counts());
    }

    /** 전체 계획을 요청했거나 요청할 회차에 계획을 받지 못했으면 다음 회차에 다시 요청한다(E5). */
    private void requestFullPlanAgain(OffsetDateTime baseAt) {
        boolean isFullPlan = calls.findRequestType(baseAt)
                .map(type -> type == RequestType.FULL_PLAN)
                .orElseGet(() -> timing.isPlanBoundary(baseAt));
        if (isFullPlan) {
            state.saveFullPlanNeeded(true);
        }
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
