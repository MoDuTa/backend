package com.moduta.prediction.infra.client.ai;

import com.moduta.prediction.application.port.PredictionRequest;
import com.moduta.prediction.domain.ops.OpsCenter;
import com.moduta.prediction.domain.refresh.CenterInput;
import com.moduta.prediction.domain.refresh.RefreshInput;
import com.moduta.prediction.domain.refresh.StationInput;
import com.moduta.prediction.domain.relocation.CurrentPlan;
import com.moduta.prediction.infra.KoreanTime;
import com.moduta.prediction.infra.client.ai.dto.PredictionClientRequest;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** 갱신 입력을 AI 예측 API의 본문으로 옮긴다. */
final class PredictionRequestBody {

    private PredictionRequestBody() {}

    /** 수요 예측과 마일리지의 본문 */
    static PredictionClientRequest of(String tenantId, PredictionRequest request) {
        return common(tenantId, request).build();
    }

    /** 트럭의 본문. 요청 종류와 센터를 더한다. */
    static PredictionClientRequest ofTruck(String tenantId, PredictionRequest request) {
        RefreshInput input = request.input();
        return common(tenantId, request)
                .planType(input.requestType().name())
                .centers(input.centers().stream()
                        .map(center -> center(center, input.opsReceivedAt()))
                        .toList())
                .build();
    }

    private static PredictionClientRequest.PredictionClientRequestBuilder common(
            String tenantId, PredictionRequest request) {
        RefreshInput input = request.input();
        return PredictionClientRequest.builder()
                .tenantId(tenantId)
                .requestId(request.requestId())
                .policySeq(request.policySeq())
                .baseTime(KoreanTime.of(input.baseAt()))
                .bundleVersion(request.bundleVersion())
                .stations(input.stations().stream()
                        .map(station -> station(station, input))
                        .toList());
    }

    private static PredictionClientRequest.Station station(StationInput station, RefreshInput input) {
        return PredictionClientRequest.Station.builder()
                .stationId(station.stationId())
                .centerId(station.centerId())
                .operating(true)
                .snapshotAt(KoreanTime.of(input.snapshotAt()))
                .receivedAt(KoreanTime.of(input.madeAt()))
                .capacity(station.rackCount())
                .normalInventory(station.stockCount())
                .rentals(station.rents())
                .returns(station.returns())
                .build();
    }

    private static PredictionClientRequest.Center center(CenterInput center, @Nullable OffsetDateTime receivedAt) {
        PredictionClientRequest.Center.CenterBuilder builder = PredictionClientRequest.Center.builder()
                .centerId(center.centerId())
                .operationsAvailable(center.ops() != null)
                .currentPlan(center.currentPlan() == null ? null : plan(center.currentPlan()));
        OpsCenter ops = center.ops();
        if (ops == null) {
            return builder.build();
        }
        return builder.snapshotAt(KoreanTime.of(ops.statusAt()))
                .receivedAt(KoreanTime.of(Objects.requireNonNull(receivedAt)))
                .planVersion(ops.fieldopsPlanVersion())
                .activeTruckCount(ops.activeVehicleCount())
                .normalLoad(ops.normalLoad())
                .damagedLoad(ops.brokenLoad())
                // AI는 0 이상만 받는다. 음수는 수동 회수로 실을 대수가 공간보다 많은 것이라 실을 곳이 없다는 뜻이다
                .freeCapacity(Math.max(0, ops.freeCapacity()))
                .stations(
                        ops.stations().stream().map(PredictionRequestBody::work).toList())
                .build();
    }

    private static PredictionClientRequest.Work work(OpsCenter.OpsStation station) {
        OffsetDateTime nextArrivalAt = station.nextArrivalAt();
        return PredictionClientRequest.Work.builder()
                .stationId(station.stationId())
                .pendingDeliveryQty(station.pendingDeployQty())
                .pendingPickupQty(station.pendingCollectQty())
                .inProgress(station.isWorking())
                .arrivalProtected(station.isArrivalProtected())
                .nextEta(nextArrivalAt == null ? null : KoreanTime.of(nextArrivalAt))
                .build();
    }

    private static PredictionClientRequest.Plan plan(CurrentPlan plan) {
        List<PredictionClientRequest.Standard> standards = plan.standards().stream()
                .map(standard -> PredictionClientRequest.Standard.builder()
                        .stationId(standard.stationId())
                        .minInventory(standard.minStock())
                        .targetInventory(standard.optimalStock())
                        .maxInventory(standard.maxStock())
                        .build())
                .toList();
        return PredictionClientRequest.Plan.builder()
                .planId(plan.planId())
                .validFrom(KoreanTime.of(plan.validFrom()))
                .validUntil(KoreanTime.of(plan.validUntil()))
                .stations(standards)
                .build();
    }
}
