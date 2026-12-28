package com.moduta.fieldops.application.operation;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_CENTER_NOT_FOUND;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.operation.dto.OperationStatusResult.*;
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
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-13 prediction용 센터별 운행 현황 제공. 한 시점(REPEATABLE_READ)의 저장 상태만 읽고 재계산을 일으키지 않는다. */
@Service
@RequiredArgsConstructor
public class GetOperationStatus {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final JdbcClient jdbc;
    private final DeploymentNames names;
    private final DatabaseTime dbTime;

    private record CenterRow(String centerId, long planVersion) {}

    private record TruckRow(String centerId, int workingTruckCount, int normalLoad, int brokenLoad) {}

    private record ManualRow(String centerId, int manualRecoveryTruckCount, int reservedManualQty) {}

    private record StationRow(
            String centerId,
            String stationId,
            int remainingDeployQty,
            int remainingCollectQty,
            boolean isWorking,
            boolean isArrivalProtected,
            @Nullable OffsetDateTime nextEtaAt) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot execute(@Nullable String centerId) {
        String tenantId = names.tenantId().orElseThrow().value();
        OffsetDateTime statusAt = dbTime.now().atOffset(KST);

        List<CenterRow> centerRows =
                jdbc.sql("""
                select c.center_id, coalesce(cs.plan_version, 0) as plan_version
                  from center_copy c
                  left join center_state cs using (center_id)
                 where (:centerId::text is null or c.center_id = :centerId)
                 order by c.center_id
                """).param("centerId", centerId).query(CenterRow.class).list();

        if (centerId != null && centerRows.isEmpty()) {
            throw new BusinessException(FOP_CENTER_NOT_FOUND);
        }
        if (centerRows.isEmpty()) {
            return new Snapshot(tenantId, List.of());
        }

        List<String> centerIds = centerRows.stream().map(CenterRow::centerId).toList();

        Map<String, TruckRow> trucksByCenter = new HashMap<>();
        jdbc.sql("""
                select d.center_id,
                       count(*) as working_truck_count,
                       coalesce(sum(d.normal_load), 0) as normal_load,
                       coalesce(sum(d.broken_load), 0) as broken_load
                  from driver d
                 where d.center_id in (:centerIds)
                   and d.active_session_id is not null
                 group by d.center_id
                """)
                .param("centerIds", centerIds)
                .query(TruckRow.class)
                .list()
                .forEach(row -> trucksByCenter.put(row.centerId(), row));

        Map<String, ManualRow> manualByCenter = new HashMap<>();
        jdbc.sql("""
                select d.center_id,
                       count(distinct d.driver_id) as manual_recovery_truck_count,
                       coalesce(sum(
                           case when vt.status = 'OPEN' and vt.work_type = 'BROKEN_RECOVER'
                                then greatest(vt.assigned_qty - vt.done_qty, 0)
                                else 0 end
                       ), 0) as reserved_manual_qty
                  from driver d
                  join visit v
                    on v.driver_id = d.driver_id
                   and v.session_id = d.active_session_id
                   and v.place_type = 'OUTSIDE'
                   and v.status in ('PLANNED', 'WORKING')
                  left join visit_task vt
                    on vt.visit_id = v.visit_id
                   and vt.status = 'OPEN'
                   and vt.work_type = 'BROKEN_RECOVER'
                 where d.center_id in (:centerIds)
                   and d.active_session_id is not null
                 group by d.center_id
                """)
                .param("centerIds", centerIds)
                .query(ManualRow.class)
                .list()
                .forEach(row -> manualByCenter.put(row.centerId(), row));

        Map<String, List<Station>> stationsByCenter = new HashMap<>();
        jdbc.sql("""
                with open_visits as (
                    select v.visit_id,
                           v.center_id,
                           v.station_id,
                           v.status,
                           v.is_arrival_protected,
                           v.eta_at
                      from visit v
                      join driver d
                        on d.driver_id = v.driver_id
                       and d.active_session_id = v.session_id
                       and d.center_id = v.center_id
                     where v.center_id in (:centerIds)
                       and v.station_id is not null
                       and v.status in ('PLANNED', 'WORKING')
                ),
                task_agg as (
                    select ov.center_id,
                           ov.station_id,
                           coalesce(sum(case when vt.work_type = 'NORMAL_DEPLOY' then greatest(vt.assigned_qty - vt.done_qty, 0) else 0 end), 0) as remaining_deploy_qty,
                           coalesce(sum(case when vt.work_type = 'NORMAL_COLLECT' then greatest(vt.assigned_qty - vt.done_qty, 0) else 0 end), 0) as remaining_collect_qty,
                           min(case when ov.status = 'PLANNED' and vt.work_type in ('NORMAL_DEPLOY', 'NORMAL_COLLECT') then ov.eta_at else null end) as next_eta_at
                      from open_visits ov
                      join visit_task vt
                        on vt.visit_id = ov.visit_id
                       and vt.status = 'OPEN'
                     group by ov.center_id, ov.station_id
                ),
                visit_agg as (
                    select ov.center_id,
                           ov.station_id,
                           bool_or(ov.status = 'WORKING') as is_working,
                           bool_or(ov.is_arrival_protected) as is_arrival_protected
                      from open_visits ov
                     group by ov.center_id, ov.station_id
                )
                select s.center_id,
                       s.station_id,
                       coalesce(ta.remaining_deploy_qty, 0) as remaining_deploy_qty,
                       coalesce(ta.remaining_collect_qty, 0) as remaining_collect_qty,
                       coalesce(va.is_working, false) as is_working,
                       coalesce(va.is_arrival_protected, false) as is_arrival_protected,
                       ta.next_eta_at
                  from station_copy s
                  left join task_agg ta on ta.center_id = s.center_id and ta.station_id = s.station_id
                  left join visit_agg va on va.center_id = s.center_id and va.station_id = s.station_id
                 where s.center_id in (:centerIds)
                   and s.status = 'OPERATING'
                 order by s.center_id, s.station_id
                """)
                .param("centerIds", centerIds)
                .query((rs, idx) -> {
                    OffsetDateTime eta = rs.getObject("next_eta_at", OffsetDateTime.class);
                    return new StationRow(
                            rs.getString("center_id"),
                            rs.getString("station_id"),
                            rs.getInt("remaining_deploy_qty"),
                            rs.getInt("remaining_collect_qty"),
                            rs.getBoolean("is_working"),
                            rs.getBoolean("is_arrival_protected"),
                            eta == null ? null : eta.withOffsetSameInstant(KST));
                })
                .list()
                .forEach(row -> stationsByCenter
                        .computeIfAbsent(row.centerId(), k -> new ArrayList<>())
                        .add(new Station(
                                row.stationId(),
                                row.remainingDeployQty(),
                                row.remainingCollectQty(),
                                row.isWorking(),
                                row.isArrivalProtected(),
                                row.nextEtaAt())));

        List<Center> centers = centerRows.stream()
                .map(center -> {
                    TruckRow truck = trucksByCenter.get(center.centerId());
                    int working = truck == null ? 0 : truck.workingTruckCount();
                    int normal = truck == null ? 0 : truck.normalLoad();
                    int broken = truck == null ? 0 : truck.brokenLoad();
                    ManualRow manual = manualByCenter.get(center.centerId());
                    int manualTrucks = manual == null ? 0 : manual.manualRecoveryTruckCount();
                    int reservedManual = manual == null ? 0 : manual.reservedManualQty();
                    int freeCapacity = Math.max(0, working * 15 - normal - broken - reservedManual);
                    List<Station> stations = List.copyOf(stationsByCenter.getOrDefault(center.centerId(), List.of()));
                    return new Center(
                            center.centerId(),
                            statusAt,
                            center.planVersion(),
                            working,
                            manualTrucks,
                            normal,
                            broken,
                            freeCapacity,
                            stations);
                })
                .toList();

        return new Snapshot(tenantId, centers);
    }
}
