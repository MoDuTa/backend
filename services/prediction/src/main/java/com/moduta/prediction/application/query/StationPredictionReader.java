package com.moduta.prediction.application.query;

import com.moduta.prediction.application.query.dto.MileagePolicyResult;
import com.moduta.prediction.application.query.dto.StationPredictionResult;
import com.moduta.prediction.application.query.dto.StationPredictionResult.StationPredictionResultBuilder;
import com.moduta.prediction.domain.copy.TargetStation;
import com.moduta.prediction.domain.forecast.ForecastRepository;
import com.moduta.prediction.domain.forecast.StationForecast;
import com.moduta.prediction.domain.mileage.MileagePolicy;
import com.moduta.prediction.domain.mileage.MileagePolicyRepository;
import com.moduta.prediction.domain.refresh.ApiType;
import com.moduta.prediction.domain.refresh.PolicyPeriod;
import com.moduta.prediction.domain.refresh.RefreshCallRepository;
import com.moduta.prediction.domain.refresh.RefreshTiming;
import com.moduta.prediction.domain.refresh.StationReasons;
import com.moduta.prediction.domain.relocation.CenterPlan;
import com.moduta.prediction.domain.relocation.PlannedStation;
import com.moduta.prediction.domain.saturation.Saturation;
import com.moduta.prediction.domain.stock.StationStock;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 예측 대상 대여소의 재고·예측 현황을 읽어 한 줄씩 만든다. 부르는 쪽이 연 한 시점에서 읽는다. */
@Component
@RequiredArgsConstructor
class StationPredictionReader {

    private final SaturationReader saturations;
    private final RefreshCallRepository calls;
    private final MileagePolicyRepository mileagePolicies;
    private final ForecastRepository forecasts;
    private final StationReasonsReader reasons;
    private final RefreshTiming timing;

    List<StationPredictionResult> read(List<TargetStation> targets, OffsetDateTime now) {
        List<String> stationIds = targets.stream().map(TargetStation::stationId).toList();
        SaturationView saturation = saturations.read(stationIds, now);
        Trucks trucks = new Trucks(saturation, stationIds, now);
        Mileages mileages = new Mileages(stationIds, now);
        Forecasts latest = new Forecasts(stationIds);
        return targets.stream()
                .map(target -> {
                    StationPredictionResultBuilder row = StationPredictionResult.builder()
                            .stationId(target.stationId())
                            .target(true)
                            .centerId(target.centerId());
                    fillSaturation(row, saturation, target.stationId());
                    trucks.fill(row, target);
                    mileages.fill(row, target);
                    latest.fill(row, target);
                    return row.build();
                })
                .toList();
    }

    private static void fillSaturation(StationPredictionResultBuilder row, SaturationView view, String stationId) {
        Saturation saturation = view.of(stationId);
        row.saturationLevel(saturation.level()).unavailableReason(saturation.unavailableReason());
        StationStock stock = view.stocks().get(stationId);
        if (stock != null) {
            row.stockCount(stock.stockCount()).stockChangedAt(stock.changedAt());
        }
    }

    /** 재고 기준, 방향과 목표, 트럭의 사유 */
    private final class Trucks {

        private final SaturationView view;
        private final List<String> stationIds;
        private final OffsetDateTime now;
        private final @Nullable OffsetDateTime lastBaseAt;
        private final Map<OffsetDateTime, StationReasons> reasonsByRound = new HashMap<>();

        Trucks(SaturationView view, List<String> stationIds, OffsetDateTime now) {
            this.view = view;
            this.stationIds = stationIds;
            this.now = now;
            this.lastBaseAt = calls.findLastFinished(ApiType.TRUCK).orElse(null);
        }

        void fill(StationPredictionResultBuilder row, TargetStation target) {
            PlannedStation planned = view.stations().get(target.stationId());
            CenterPlan stationPlan = planned == null ? null : view.plans().get(planned.centerId());
            boolean isPlanned = stationPlan != null && stationPlan.isValidAt(now);
            if (planned != null && stationPlan != null && isPlanned) {
                row.planId(stationPlan.planId())
                        .minStock(planned.standard().minStock())
                        .optimalStock(planned.standard().optimalStock())
                        .maxStock(planned.standard().maxStock())
                        .standardValidFrom(stationPlan.validFrom())
                        .standardValidUntil(stationPlan.validUntil());
            }

            // 계획에 없는 대여소는 담당 센터의 목표와 사유를 본다
            String centerId = planned != null && isPlanned ? planned.centerId() : target.centerId();
            CenterPlan plan = centerId == null ? null : view.plans().get(centerId);
            OffsetDateTime round = lastBaseAt;
            if (plan != null && plan.isTargetValidAt(now)) {
                round = plan.targetBaseAt();
                row.targetValidFrom(plan.targetValidFrom()).targetValidUntil(plan.targetValidUntil());
                if (planned != null && isPlanned) {
                    row.direction(planned.direction()).truckTargetStock(planned.truckTargetStock());
                }
            }
            if (round == null) {
                return;
            }
            String reason = reasonsByRound
                    .computeIfAbsent(round, base -> reasons.read(ApiType.TRUCK, base, stationIds))
                    .find(target.stationId(), centerId);
            if (reason == null
                    && planned != null
                    && stationPlan != null
                    && stationPlan.targetBaseAt().isEqual(round)) {
                reason = planned.policyReason();
            }
            row.truckReason(reason);
        }
    }

    /** 지금 유효한 마일리지 정책과 그 회차의 사유. 유효한 회차가 없으면 가장 최근에 끝난 호출의 사유만 준다. */
    private final class Mileages {

        private final @Nullable PolicyPeriod period;
        private final Map<String, MileagePolicy> policies;
        private final StationReasons reasonsOfRound;

        Mileages(List<String> stationIds, OffsetDateTime now) {
            this.period =
                    calls.findMileagePeriod(now, now.minus(timing.period())).orElse(null);
            OffsetDateTime round = period != null
                    ? period.baseAt()
                    : calls.findLastFinished(ApiType.MILEAGE).orElse(null);
            this.policies = round == null ? Map.of() : mileagePolicies.find(round, stationIds);
            this.reasonsOfRound = reasons.read(ApiType.MILEAGE, round, stationIds);
        }

        void fill(StationPredictionResultBuilder row, TargetStation target) {
            MileagePolicy policy = policies.get(target.stationId());
            if (policy != null) {
                row.mileageReason(policy.policyReason());
                if (period != null) {
                    row.mileagePolicy(MileagePolicyResult.of(policy, period));
                }
                return;
            }
            String reason = reasonsOfRound.find(target.stationId(), target.centerId());
            row.mileageReason(reason);
            // 사유도 없으면 이 회차의 입력을 모은 뒤에 예측 대상이 된 대여소라 보류가 아니다
            if (period != null && reason != null) {
                row.mileagePolicy(MileagePolicyResult.held(period));
            }
        }
    }

    /** 가장 최근 예측값과, 가장 최근에 끝난 호출의 사유. 이번에 보류됐으면 앞 회차의 예측값과 이번 사유가 함께 나간다. */
    private final class Forecasts {

        private final Map<String, StationForecast> latest;
        private final StationReasons lastReasons;

        Forecasts(List<String> stationIds) {
            this.latest = forecasts.findLatest(stationIds);
            this.lastReasons = reasons.read(
                    ApiType.FORECAST, calls.findLastFinished(ApiType.FORECAST).orElse(null), stationIds);
        }

        void fill(StationPredictionResultBuilder row, TargetStation target) {
            StationForecast forecast = latest.get(target.stationId());
            row.forecasts(forecast == null ? List.of() : forecast.horizons())
                    .forecastBaseAt(forecast == null ? null : forecast.baseAt())
                    .forecastReason(lastReasons.find(target.stationId(), target.centerId()));
        }
    }
}
