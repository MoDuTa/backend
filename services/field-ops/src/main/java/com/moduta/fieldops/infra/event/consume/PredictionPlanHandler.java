package com.moduta.fieldops.infra.event.consume;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.fieldops.application.plan.ReceiveRelocationPlan;
import com.moduta.fieldops.application.plan.ReceiveTruckTargets;
import com.moduta.fieldops.application.plan.RunCenterJudgment;
import com.moduta.fieldops.application.plan.RunCenterJudgment.JudgmentRequest;
import com.moduta.fieldops.application.plan.RunCenterJudgment.JudgmentTrigger;
import com.moduta.fieldops.application.plan.dto.RelocationPlanCommand;
import com.moduta.fieldops.application.plan.dto.TruckTargetsCommand;
import com.moduta.fieldops.infra.event.consume.dto.RelocationPlanPayload;
import com.moduta.fieldops.infra.event.consume.dto.TruckTargetsPayload;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** F-FOP-09 prediction 재배치 전체 계획(EV-PRD-02)과 10분 트럭 목표(EV-PRD-03) 수신. */
@Component
@RequiredArgsConstructor
public class PredictionPlanHandler {
    private static final Logger log = LoggerFactory.getLogger(PredictionPlanHandler.class);
    private static final EventType<RelocationPlanPayload> RELOCATION_PLAN =
            new EventType<>("EV-PRD-02", 1, RelocationPlanPayload.class);
    private static final EventType<TruckTargetsPayload> TRUCK_TARGETS =
            new EventType<>("EV-PRD-03", 1, TruckTargetsPayload.class);

    private final EventProcessor events;
    private final DeploymentNames names;
    private final ReceiveRelocationPlan receiveRelocationPlan;
    private final ReceiveTruckTargets receiveTruckTargets;
    private final RunCenterJudgment runCenterJudgment;

    @KafkaListener(topics = "#{@regionTopics.of('prediction','relocation-plan')}")
    public void relocationPlan(EventEnvelope event) {
        String tenantId = requireRegionalTenant(event);
        AtomicReference<RelocationPlanCommand> accepted = new AtomicReference<>();
        events.process(event, RELOCATION_PLAN, payload -> {
            RelocationPlanCommand command = toPlanCommand(tenantId, payload);
            if (receiveRelocationPlan.execute(command)) {
                accepted.set(command);
            }
        });
        RelocationPlanCommand command = accepted.get();
        if (command != null) {
            triggerJudgment(command.centerId(), JudgmentTrigger.PLAN_EVENT, command.baseAt());
        }
    }

    @KafkaListener(topics = "#{@regionTopics.of('prediction','truck-targets')}")
    public void truckTargets(EventEnvelope event) {
        String tenantId = requireRegionalTenant(event);
        AtomicReference<TruckTargetsCommand> accepted = new AtomicReference<>();
        events.process(event, TRUCK_TARGETS, payload -> {
            TruckTargetsCommand command = toTargetsCommand(tenantId, payload);
            if (receiveTruckTargets.execute(command)) {
                accepted.set(command);
            }
        });
        TruckTargetsCommand command = accepted.get();
        if (command != null) {
            triggerJudgment(command.centerId(), JudgmentTrigger.TARGET_EVENT, command.baseAt());
        }
    }

    private void triggerJudgment(String centerId, JudgmentTrigger trigger, OffsetDateTime baseAt) {
        try {
            runCenterJudgment.execute(JudgmentRequest.forEvent(centerId, trigger, baseAt));
        } catch (RuntimeException ex) {
            log.warn("예측 이벤트 후속 판단 실패 centerId={} trigger={}: {}", centerId, trigger, ex.getMessage());
        }
    }

    private String requireRegionalTenant(EventEnvelope event) {
        String envelopeTenant = event.tenantId();
        String regionalTenant = names.tenantId().orElseThrow().value();
        if (envelopeTenant == null || !regionalTenant.equals(envelopeTenant)) {
            throw new UnreadableEventException("예측 이벤트 지자체 불일치");
        }
        return regionalTenant;
    }

    private static RelocationPlanCommand toPlanCommand(String tenantId, RelocationPlanPayload payload) {
        String payloadTenant = requireText(payload.tenantId());
        if (!tenantId.equals(payloadTenant)) {
            throw new UnreadableEventException("재배치 전체 계획 지자체 불일치");
        }
        List<RelocationPlanPayload.StationPlan> stations = payload.stations();
        if (stations == null) {
            throw new UnreadableEventException("재배치 전체 계획 대여소 목록 누락");
        }
        List<RelocationPlanCommand.StationItem> items = stations.stream()
                .map(s -> s == null
                        ? new RelocationPlanCommand.StationItem(null, null, null, null, null, null, null, null)
                        : new RelocationPlanCommand.StationItem(
                                s.stationId(),
                                s.applyType(),
                                s.minStock(),
                                s.optimalStock(),
                                s.maxStock(),
                                s.direction(),
                                s.truckTargetStock(),
                                s.recommendedQty()))
                .toList();
        return new RelocationPlanCommand(
                payloadTenant,
                requireText(payload.centerId()),
                requireText(payload.planId()),
                requireTime(payload.baseAt()),
                requirePositive(payload.policySeq()),
                requireText(payload.policyId()),
                requireText(payload.policyModelVersion()),
                requireTime(payload.validFrom()),
                requireTime(payload.validUntil()),
                requireTime(payload.initialTargetUntil()),
                items);
    }

    private static TruckTargetsCommand toTargetsCommand(String tenantId, TruckTargetsPayload payload) {
        String payloadTenant = requireText(payload.tenantId());
        if (!tenantId.equals(payloadTenant)) {
            throw new UnreadableEventException("재배치 전체 목표 지자체 불일치");
        }
        List<TruckTargetsPayload.StationTarget> stations = payload.stations();
        if (stations == null) {
            throw new UnreadableEventException("재배치 전체 목표 대여소 목록 누락");
        }
        List<TruckTargetsCommand.StationItem> items = stations.stream()
                .map(s -> s == null
                        ? new TruckTargetsCommand.StationItem(null, null, null)
                        : new TruckTargetsCommand.StationItem(s.stationId(), s.direction(), s.truckTargetStock()))
                .toList();
        return new TruckTargetsCommand(
                payloadTenant,
                requireText(payload.centerId()),
                requireText(payload.planId()),
                requireTime(payload.baseAt()),
                requirePositive(payload.policySeq()),
                requireText(payload.policyId()),
                payload.policyModelVersion(),
                requireTime(payload.validFrom()),
                requireTime(payload.validUntil()),
                items);
    }

    private static String requireText(@Nullable String value) {
        if (value == null || value.isBlank()) {
            throw new UnreadableEventException("예측 이벤트 필수 문자열 누락");
        }
        return value;
    }

    private static OffsetDateTime requireTime(@Nullable OffsetDateTime value) {
        if (value == null) {
            throw new UnreadableEventException("예측 이벤트 필수 시각 누락");
        }
        return value;
    }

    private static long requirePositive(@Nullable Long value) {
        if (value == null || value < 1) {
            throw new UnreadableEventException("예측 이벤트 정책 순번 오류");
        }
        return value;
    }
}
