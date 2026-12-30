package com.moduta.fieldops.domain.area;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-FOP-01·11 권역 변경과 대여소 사본 변경이 공통으로 사용하는 이관 처리. */
@Repository
@RequiredArgsConstructor
public class StationTransfers {
    private final JdbcClient jdbc;
    private final ReleaseAlerts alerts;

    // 지역 스키마마다 권역 교체끼리만 직렬화한다. 사본끼리는 동시에 처리할 수 있다.
    public void lockRegions(boolean replace) {
        jdbc.sql(
                        replace
                                ? "lock table center_region in share row exclusive mode"
                                : "lock table center_region in share mode")
                .update();
    }

    public int refresh(List<String> stations, @Nullable String actor) {
        if (stations.isEmpty()) return 0;
        // 작업 시작과 경합하면 방문 잠금을 얻은 후 새 스냅샷에서 WORKING을 확인한다.
        jdbc.sql("""
                select visit_id from visit where station_id in (:ids) and status='PLANNED'
                order by visit_id for update
                """).param("ids", stations).query(String.class).list();
        var moving = jdbc.sql("""
                select s.station_id from station_copy s join station_destination d using(station_id)
                where s.station_id in (:ids) and s.center_id is distinct from d.destination
                order by s.station_id
                """).param("ids", stations).query(String.class).list();
        int released = moving.isEmpty() ? 0 : release(moving, actor);
        jdbc.sql("""
                with targets as (
                select s.station_id,d.destination,s.center_id is not null and s.center_id is distinct from d.destination
                and exists(select 1 from visit v where v.station_id=s.station_id and v.status in ('PLANNED','WORKING')) as pending
                from station_copy s join station_destination d using(station_id) where s.station_id in (:ids)
                )
                update station_copy s set center_id=case when t.pending then s.center_id else t.destination end,
                is_transfer_pending=t.pending from targets t where t.station_id=s.station_id and
                (s.is_transfer_pending is distinct from t.pending or (not t.pending and s.center_id is distinct from t.destination))
                """).param("ids", stations).update();
        return released;
    }

    private int release(List<String> moving, @Nullable String actor) {
        // 해제 이력, 미수거 자전거, 작업, 방문을 모두 같은 트랜잭션에서 닫는다.
        var canceled = jdbc.sql("""
                update visit v set status='CANCELED',closed_at=now(),close_reason='REGION_CHANGED'
                where v.station_id in (:ids) and v.status='PLANNED'
                and not exists (select 1 from scan q where q.visit_id=v.visit_id and q.status='PROCESSING')
                and not exists (select 1 from not_found_report nf where nf.visit_id=v.visit_id and nf.status='PROCESSING')
                returning v.visit_id
                """).param("ids", moving).query(String.class).list();
        if (canceled.isEmpty()) return 0;
        var changes = jdbc.sql("""
                with tasks as (
                update visit_task t set status='CANCELED',closed_at=now(),assign_seq=assign_seq+1
                from visit c where t.visit_id=c.visit_id and c.visit_id in (:visits) and t.status='OPEN'
                returning t.task_id,t.assign_seq,c.driver_id,c.plan_version,t.station_id,t.assigned_qty
                ), bikes as (
                update task_bike b set status='RELEASED',closed_at=now() from tasks t
                where b.task_id=t.task_id and b.status='PENDING'
                )
                insert into task_assignment_change(task_id,assign_seq,driver_id,plan_version,change_type,cause,
                old_station_id,old_qty,operator_id,occurred_at,valid_until)
                select task_id,assign_seq,driver_id,plan_version,'RELEASE',:cause,station_id,assigned_qty,:actor,
                now(),now()+interval '30 minutes' from tasks
                returning task_id,assign_seq,driver_id,plan_version,cause,old_station_id,occurred_at,valid_until
                """)
                .param("visits", canceled)
                .param("actor", actor)
                .param("cause", actor == null ? "AUTO" : "ADMIN")
                .query(ReleaseAlerts.Release.class)
                .list();
        changes.forEach(alerts::record);
        return canceled.size();
    }
}
