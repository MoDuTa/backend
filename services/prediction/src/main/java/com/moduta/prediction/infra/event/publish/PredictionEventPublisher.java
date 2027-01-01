package com.moduta.prediction.infra.event.publish;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.prediction.application.port.PredictionEventPort;
import com.moduta.prediction.domain.mileage.MileagePolicy;
import com.moduta.prediction.domain.refresh.PolicyPeriod;
import com.moduta.prediction.domain.relocation.CenterTargets;
import com.moduta.prediction.domain.relocation.RelocationPlan;
import com.moduta.prediction.domain.relocation.TruckGoal;
import com.moduta.prediction.infra.KoreanTime;
import com.moduta.prediction.infra.event.publish.dto.MileagePolicyPayload;
import com.moduta.prediction.infra.event.publish.dto.RelocationPlanPayload;
import com.moduta.prediction.infra.event.publish.dto.TruckTargetsPayload;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** EV-PRD-01·02·03. 결과를 저장하는 트랜잭션에서 아웃박스에 남긴다. */
@Component
@RequiredArgsConstructor
class PredictionEventPublisher implements PredictionEventPort {

    private static final EventType<MileagePolicyPayload> MILEAGE_POLICY =
            new EventType<>("EV-PRD-01", 1, MileagePolicyPayload.class);
    private static final EventType<RelocationPlanPayload> RELOCATION_PLAN =
            new EventType<>("EV-PRD-02", 1, RelocationPlanPayload.class);
    private static final EventType<TruckTargetsPayload> TRUCK_TARGETS =
            new EventType<>("EV-PRD-03", 1, TruckTargetsPayload.class);

    private final Outbox outbox;
    private final DeploymentNames names;

    @Override
    public void publishMileagePolicy(PolicyPeriod period, List<String> targetStationIds, List<MileagePolicy> policies) {
        Map<String, MileagePolicy> policyByStation =
                policies.stream().collect(Collectors.toMap(MileagePolicy::stationId, Function.identity()));
        MileagePolicyPayload payload = MileagePolicyPayload.builder()
                .tenantId(tenantId())
                .baseAt(KoreanTime.of(period.baseAt()))
                .policySeq(period.policySeq())
                .validFrom(KoreanTime.of(period.validFrom()))
                .validUntil(KoreanTime.of(period.validUntil()))
                .stations(targetStationIds.stream()
                        .map(id -> mileageStation(id, policyByStation.get(id)))
                        .toList())
                .build();
        outbox.add(OutboxEvent.of(MILEAGE_POLICY, "mileage-policy", tenantId(), payload)
                .withOccurredAt(period.validFrom().toInstant()));
    }

    @Override
    public void publishRelocationPlan(PolicyPeriod period, RelocationPlan plan) {
        Map<String, TruckGoal> goals = plan.goalsByStation();
        RelocationPlanPayload payload = RelocationPlanPayload.builder()
                .tenantId(tenantId())
                .centerId(plan.centerId())
                .planId(plan.planId())
                .baseAt(KoreanTime.of(period.baseAt()))
                .policySeq(period.policySeq())
                .validFrom(KoreanTime.of(plan.validFrom()))
                .validUntil(KoreanTime.of(plan.validUntil()))
                .initialTargetUntil(KoreanTime.of(period.validUntil()))
                .stations(plan.standards().stream()
                        .map(standard -> {
                            TruckGoal goal = goals.get(standard.stationId());
                            return RelocationPlanPayload.Station.builder()
                                    .stationId(standard.stationId())
                                    .minStock(standard.minStock())
                                    .optimalStock(standard.optimalStock())
                                    .maxStock(standard.maxStock())
                                    .direction(
                                            goal == null
                                                    ? null
                                                    : goal.direction().name())
                                    .truckTargetStock(goal == null ? null : goal.truckTargetStock())
                                    .build();
                        })
                        .toList())
                .build();
        outbox.add(OutboxEvent.of(RELOCATION_PLAN, "relocation-plan", plan.centerId(), payload)
                .withOccurredAt(period.validFrom().toInstant()));
    }

    @Override
    public void publishTruckTargets(PolicyPeriod period, CenterTargets targets) {
        TruckTargetsPayload payload = TruckTargetsPayload.builder()
                .tenantId(tenantId())
                .centerId(targets.centerId())
                .planId(targets.planId())
                .baseAt(KoreanTime.of(period.baseAt()))
                .policySeq(period.policySeq())
                .validFrom(KoreanTime.of(period.validFrom()))
                .validUntil(KoreanTime.of(period.validUntil()))
                .stations(targets.goals().stream()
                        .map(goal -> TruckTargetsPayload.Station.builder()
                                .stationId(goal.stationId())
                                .direction(goal.direction().name())
                                .truckTargetStock(goal.truckTargetStock())
                                .build())
                        .toList())
                .build();
        outbox.add(OutboxEvent.of(TRUCK_TARGETS, "truck-targets", targets.centerId(), payload)
                .withOccurredAt(period.validFrom().toInstant()));
    }

    private static MileagePolicyPayload.Station mileageStation(String stationId, @Nullable MileagePolicy policy) {
        if (policy == null) {
            return MileagePolicyPayload.Station.builder()
                    .stationId(stationId)
                    .isHeld(true)
                    .build();
        }
        return MileagePolicyPayload.Station.builder()
                .stationId(stationId)
                .isHeld(false)
                .isRentPaid(policy.isRentPaid())
                .rentAmount(policy.rentAmount())
                .isReturnPaid(policy.isReturnPaid())
                .returnAmount(policy.returnAmount())
                .build();
    }

    private String tenantId() {
        return names.tenantId().orElseThrow().value();
    }
}
