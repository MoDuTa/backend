package com.moduta.mileage.domain.target;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** F-MIL-04·05·06 지자체 최신 정책(tenant_policy) 및 대여소 마일리지 대상 이력(station_target) 저장소. */
public interface TargetRepository {

    /**
     * 더 큰 policy_seq일 때만 tenant_policy를 upsert한다.
     *
     * @return 이번 정책이 최신으로 반영되었으면 true, 같거나 오래된 순번이면 false
     */
    boolean upsertTenantPolicyIfNewer(
            String tenantId,
            long policySeq,
            String policyId,
            String modelVersion,
            Instant forecastAt,
            Instant validFrom,
            Instant validTo,
            int stationCount,
            Instant receivedAt);

    Optional<TenantPolicyRow> findTenantPolicy(String tenantId);

    /** 재판정과 정책 저장을 직렬화하기 위해 tenant_policy 행을 FOR UPDATE로 잠그고 조회한다. */
    Optional<TenantPolicyRow> lockTenantPolicy(String tenantId);

    void insertStationTargetIfAbsent(StationTargetInsert row);

    /** 최신 정책(policy_seq)에서 각 대여소의 원본 POLICY 판정 행을 조회한다(예산/지자체 상태 변경 시 일괄 재판정 기준). */
    List<PolicyStationBaseline> findPolicyBaselines(String tenantId, long policySeq);

    /** API-MIL-07: 요청 대여소 목록의 지금 시각(now) 기준 유효한 최신 판정(target_seq DESC)을 조회한다. */
    Map<String, StationTargetView> findCurrentValidTargets(String tenantId, List<String> stationIds, Instant now);

    /** F-MIL-06: 특정 대여소·시각(at)에 유효 구간(valid_from <= at < valid_to)이 걸리는 최신 판정을 조회한다. */
    Optional<StationTargetAtTime> findValidTargetAt(String tenantId, String stationId, Instant at);

    record TenantPolicyRow(
            String tenantId,
            long lastPolicySeq,
            String policyId,
            String modelVersion,
            Instant forecastAt,
            Instant validFrom,
            Instant validTo,
            int stationCount) {}

    record StationTargetInsert(
            String tenantId,
            String stationId,
            String policyId,
            long policySeq,
            String modelVersion,
            Instant validFrom,
            Instant validTo,
            int aiRentAmount,
            int aiReturnAmount,
            String ruleId,
            TargetType targetType,
            int expectedRent,
            int expectedReturn,
            DecideCause decideCause,
            long causeNo,
            Instant decidedAt) {}

    record PolicyStationBaseline(
            String stationId,
            String policyId,
            long policySeq,
            String modelVersion,
            Instant validFrom,
            Instant validTo,
            int aiRentAmount,
            int aiReturnAmount,
            String ruleId) {}

    record StationTargetView(
            String stationId,
            TargetType targetType,
            int expectedRent,
            int expectedReturn,
            Instant validFrom,
            Instant validTo,
            Instant decidedAt) {}

    record StationTargetAtTime(
            long targetSeq,
            TargetType targetType,
            int aiRentAmount,
            int aiReturnAmount,
            int expectedRent,
            int expectedReturn,
            DecideCause decideCause) {}
}
