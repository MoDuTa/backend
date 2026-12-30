package com.moduta.fieldops.application.plan;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.plan.dto.RelocationPlanCommand;
import com.moduta.fieldops.application.plan.dto.RelocationPlanCommand.StationItem;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-09 2시간 재배치 전체 계획(EV-PRD-02) 수신 및 저장. */
@Service
@RequiredArgsConstructor
public class ReceiveRelocationPlan {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String APPLY_POLICY = "FORECAST_POLICY";
    private static final String APPLY_FORECAST_ONLY = "FORECAST_ONLY";

    private final JdbcClient jdbc;
    private final DeploymentNames names;
    private final DatabaseTime dbTime;

    private record ValidBasis(
            String stationId,
            int minQty,
            int targetQty,
            int maxQty,
            boolean policyApplied,
            @Nullable Integer recommendedQty) {}

    private record ValidInitialTarget(
            String stationId, String direction, @Nullable Integer targetStock) {}

    @Transactional
    public boolean execute(RelocationPlanCommand command) {
        validateHeader(command);

        OffsetDateTime now = dbTime.now().atOffset(KST);
        if (!now.isBefore(command.validUntil())) {
            return false;
        }

        boolean centerExists = jdbc.sql("select exists (select 1 from center_copy where center_id = ?)")
                .param(command.centerId())
                .query(Boolean.class)
                .single();
        if (!centerExists) {
            return false;
        }

        jdbc.sql("insert into center_state (center_id) values (?) on conflict do nothing")
                .param(command.centerId())
                .update();

        long lastPolicySeq = jdbc.sql("select last_policy_seq from center_state where center_id = ? for update")
                .param(command.centerId())
                .query(Long.class)
                .single();
        if (lastPolicySeq >= command.policySeq()) {
            return false;
        }

        Map<String, Integer> centerStations = loadCenterStations(command.centerId());
        Map<String, Integer> counts = countStationIds(command.stations());

        boolean initialTargetActive = command.initialTargetUntil() != null
                && command.validFrom().isBefore(command.initialTargetUntil())
                && now.isBefore(command.initialTargetUntil());

        List<ValidBasis> bases = new ArrayList<>();
        List<ValidInitialTarget> targets = new ArrayList<>();
        boolean hasPolicyApplied = false;

        for (StationItem item : command.stations()) {
            String stationId = item.stationId();
            if (stationId == null || stationId.isBlank() || counts.getOrDefault(stationId, 0) != 1) {
                continue;
            }
            Integer rackCount = centerStations.get(stationId);
            if (rackCount == null) {
                continue;
            }
            Integer min = item.minStock();
            Integer optimal = item.optimalStock();
            Integer max = item.maxStock();
            if (min == null || optimal == null || max == null) {
                continue;
            }
            if (min < 0 || min > optimal || optimal > max || max > rackCount) {
                continue;
            }

            boolean policyApplied;
            if (APPLY_POLICY.equals(item.applyType())) {
                policyApplied = true;
            } else if (APPLY_FORECAST_ONLY.equals(item.applyType())) {
                policyApplied = false;
            } else {
                continue;
            }

            if (policyApplied) {
                hasPolicyApplied = true;
            }

            ValidInitialTarget validTarget =
                    policyApplied ? validateInitialTarget(stationId, min, optimal, max, item) : null;
            Integer storedRecommendedQty =
                    validTarget != null && !"NONE".equals(validTarget.direction()) ? item.recommendedQty() : null;

            bases.add(new ValidBasis(stationId, min, optimal, max, policyApplied, storedRecommendedQty));
            if (initialTargetActive && validTarget != null) {
                targets.add(validTarget);
            }
        }

        OffsetDateTime storedInitialTargetUntil = hasPolicyApplied
                        && command.initialTargetUntil() != null
                        && command.validFrom().isBefore(command.initialTargetUntil())
                ? command.initialTargetUntil()
                : null;

        jdbc.sql("""
                insert into ai_plan (
                    center_id, ai_plan_id, policy_seq, policy_id, policy_version,
                    window_start, window_end, initial_target_until, source, received_at
                ) values (
                    :centerId, :planId, :policySeq, :policyId, :policyVersion,
                    :windowStart, :windowEnd, :initialTargetUntil, 'EVENT', :receivedAt
                )
                on conflict (center_id, ai_plan_id) do update set
                    policy_seq = excluded.policy_seq,
                    policy_id = excluded.policy_id,
                    policy_version = excluded.policy_version,
                    window_start = excluded.window_start,
                    window_end = excluded.window_end,
                    initial_target_until = excluded.initial_target_until,
                    source = excluded.source,
                    received_at = excluded.received_at,
                    updated_at = now()
                """)
                .param("centerId", command.centerId())
                .param("planId", command.planId())
                .param("policySeq", command.policySeq())
                .param("policyId", command.policyId())
                .param("policyVersion", command.policyModelVersion(), Types.VARCHAR)
                .param("windowStart", command.validFrom(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("windowEnd", command.validUntil(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("initialTargetUntil", storedInitialTargetUntil, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("receivedAt", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();

        int updated = jdbc.sql("""
                update center_state
                   set current_ai_plan_id = :planId,
                       last_policy_seq = :policySeq,
                       updated_at = now()
                 where center_id = :centerId
                   and last_policy_seq < :policySeq
                """)
                .param("planId", command.planId())
                .param("policySeq", command.policySeq())
                .param("centerId", command.centerId())
                .update();
        if (updated != 1) {
            return false;
        }

        jdbc.sql("delete from station_stock_basis where center_id = :centerId and ai_plan_id = :planId")
                .param("centerId", command.centerId())
                .param("planId", command.planId())
                .update();

        for (ValidBasis basis : bases) {
            jdbc.sql("""
                    insert into station_stock_basis (
                        center_id, ai_plan_id, station_id,
                        min_qty, target_qty, max_qty, is_policy_applied, recommended_qty
                    ) values (
                        :centerId, :planId, :stationId,
                        :minQty, :targetQty, :maxQty, :policyApplied, :recommendedQty
                    )
                    """)
                    .param("centerId", command.centerId())
                    .param("planId", command.planId())
                    .param("stationId", basis.stationId())
                    .param("minQty", basis.minQty())
                    .param("targetQty", basis.targetQty())
                    .param("maxQty", basis.maxQty())
                    .param("policyApplied", basis.policyApplied())
                    .param("recommendedQty", basis.recommendedQty(), Types.INTEGER)
                    .update();
        }

        OffsetDateTime targetUntil = command.initialTargetUntil();
        if (initialTargetActive && targetUntil != null) {
            for (ValidInitialTarget target : targets) {
                jdbc.sql("""
                        insert into truck_target (
                            station_id, center_id, ai_plan_id, policy_seq, policy_id,
                            direction, target_stock, valid_from, valid_until, source
                        ) values (
                            :stationId, :centerId, :planId, :policySeq, :policyId,
                            :direction, :targetStock, :validFrom, :validUntil, 'PLAN'
                        )
                        on conflict (station_id) do update set
                            center_id = excluded.center_id,
                            ai_plan_id = excluded.ai_plan_id,
                            policy_seq = excluded.policy_seq,
                            policy_id = excluded.policy_id,
                            direction = excluded.direction,
                            target_stock = excluded.target_stock,
                            valid_from = excluded.valid_from,
                            valid_until = excluded.valid_until,
                            source = excluded.source,
                            updated_at = now()
                        where truck_target.policy_seq < excluded.policy_seq
                        """)
                        .param("stationId", target.stationId())
                        .param("centerId", command.centerId())
                        .param("planId", command.planId())
                        .param("policySeq", command.policySeq())
                        .param("policyId", command.policyId())
                        .param("direction", target.direction())
                        .param("targetStock", target.targetStock(), Types.INTEGER)
                        .param("validFrom", command.validFrom(), Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("validUntil", targetUntil, Types.TIMESTAMP_WITH_TIMEZONE)
                        .update();
            }
        }

        return true;
    }

    private void validateHeader(RelocationPlanCommand command) {
        String tenant = names.tenantId().orElseThrow().value();
        if (!tenant.equals(command.tenantId())
                || command.centerId().isBlank()
                || command.centerId().length() > 40
                || command.planId().isBlank()
                || command.planId().length() > 80
                || command.policyId().isBlank()
                || command.policyId().length() > 80
                || command.policySeq() < 1
                || !command.validFrom().isBefore(command.validUntil())
                || (command.policyModelVersion() != null
                        && command.policyModelVersion().length() > 40)) {
            throw new UnreadableEventException("재배치 전체 계획 필수 항목 오류");
        }
    }

    private Map<String, Integer> loadCenterStations(String centerId) {
        Map<String, Integer> result = new HashMap<>();
        jdbc.sql("select station_id, rack_count from station_copy where center_id = ?")
                .param(centerId)
                .query(rs -> {
                    result.put(rs.getString("station_id"), rs.getInt("rack_count"));
                });
        return result;
    }

    private static Map<String, Integer> countStationIds(List<StationItem> stations) {
        Map<String, Integer> counts = new HashMap<>();
        for (StationItem item : stations) {
            if (item.stationId() != null && !item.stationId().isBlank()) {
                counts.merge(item.stationId(), 1, Integer::sum);
            }
        }
        return counts;
    }

    private static @Nullable ValidInitialTarget validateInitialTarget(
            String stationId, int min, int optimal, int max, StationItem item) {
        String direction = item.direction();
        if (direction == null) {
            return null;
        }
        Integer targetStock = item.truckTargetStock();
        Integer recommendedQty = item.recommendedQty();
        return switch (direction) {
            case "DEPLOY" ->
                targetStock != null
                                && targetStock >= min
                                && targetStock <= optimal
                                && (recommendedQty == null || recommendedQty >= 0)
                        ? new ValidInitialTarget(stationId, direction, targetStock)
                        : null;
            case "COLLECT" ->
                targetStock != null
                                && targetStock >= optimal
                                && targetStock <= max
                                && (recommendedQty == null || recommendedQty >= 0)
                        ? new ValidInitialTarget(stationId, direction, targetStock)
                        : null;
            case "NONE" -> targetStock == null ? new ValidInitialTarget(stationId, direction, null) : null;
            default -> null;
        };
    }
}
