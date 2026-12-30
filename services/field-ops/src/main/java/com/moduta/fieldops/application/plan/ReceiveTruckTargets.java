package com.moduta.fieldops.application.plan;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.plan.dto.TruckTargetsCommand;
import com.moduta.fieldops.application.plan.dto.TruckTargetsCommand.StationItem;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-09 10분 재배치 전체 목표(EV-PRD-03) 수신 및 저장. */
@Service
@RequiredArgsConstructor
public class ReceiveTruckTargets {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final JdbcClient jdbc;
    private final DeploymentNames names;
    private final DatabaseTime dbTime;

    private record BasisRow(int minQty, int targetQty, int maxQty, boolean policyApplied) {}

    @Transactional
    public boolean execute(TruckTargetsCommand command) {
        validateHeader(command);

        OffsetDateTime now = dbTime.now().atOffset(KST);
        if (!now.isBefore(command.validUntil())) {
            return false;
        }

        int updated = jdbc.sql("""
                update center_state
                   set last_policy_seq = :policySeq,
                       updated_at = now()
                 where center_id = :centerId
                   and current_ai_plan_id = :planId
                   and last_policy_seq < :policySeq
                """)
                .param("policySeq", command.policySeq())
                .param("centerId", command.centerId())
                .param("planId", command.planId())
                .update();
        if (updated != 1) {
            return false;
        }

        Map<String, BasisRow> bases = loadPolicyBases(command.centerId(), command.planId());
        Map<String, Integer> counts = countStationIds(command.stations());

        for (StationItem item : command.stations()) {
            String stationId = item.stationId();
            if (stationId == null || stationId.isBlank() || counts.getOrDefault(stationId, 0) != 1) {
                continue;
            }
            BasisRow basis = bases.get(stationId);
            if (basis == null || !basis.policyApplied()) {
                continue;
            }
            String direction = item.direction();
            if (!isValidTarget(direction, item.truckTargetStock(), basis)) {
                continue;
            }

            jdbc.sql("""
                    insert into truck_target (
                        station_id, center_id, ai_plan_id, policy_seq, policy_id,
                        direction, target_stock, valid_from, valid_until, source
                    ) values (
                        :stationId, :centerId, :planId, :policySeq, :policyId,
                        :direction, :targetStock, :validFrom, :validUntil, 'TARGET'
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
                    .param("stationId", stationId)
                    .param("centerId", command.centerId())
                    .param("planId", command.planId())
                    .param("policySeq", command.policySeq())
                    .param("policyId", command.policyId())
                    .param("direction", direction)
                    .param("targetStock", item.truckTargetStock(), Types.INTEGER)
                    .param("validFrom", command.validFrom(), Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("validUntil", command.validUntil(), Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
        }

        return true;
    }

    private void validateHeader(TruckTargetsCommand command) {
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
            throw new UnreadableEventException("재배치 전체 목표 필수 항목 오류");
        }
    }

    private Map<String, BasisRow> loadPolicyBases(String centerId, String planId) {
        Map<String, BasisRow> result = new HashMap<>();
        jdbc.sql("""
                select b.station_id, b.min_qty, b.target_qty, b.max_qty, b.is_policy_applied
                  from station_stock_basis b
                  join station_copy s on s.station_id = b.station_id
                 where b.center_id = :centerId
                   and b.ai_plan_id = :planId
                   and s.center_id = :centerId
                """).param("centerId", centerId).param("planId", planId).query(rs -> {
            result.put(
                    rs.getString("station_id"),
                    new BasisRow(
                            rs.getInt("min_qty"),
                            rs.getInt("target_qty"),
                            rs.getInt("max_qty"),
                            rs.getBoolean("is_policy_applied")));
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

    private static boolean isValidTarget(
            @org.jspecify.annotations.Nullable String direction,
            @org.jspecify.annotations.Nullable Integer targetStock,
            BasisRow basis) {
        if (direction == null) {
            return false;
        }
        return switch (direction) {
            case "DEPLOY" -> targetStock != null && targetStock >= basis.minQty() && targetStock <= basis.targetQty();
            case "COLLECT" -> targetStock != null && targetStock >= basis.targetQty() && targetStock <= basis.maxQty();
            case "NONE" -> targetStock == null;
            default -> false;
        };
    }
}
