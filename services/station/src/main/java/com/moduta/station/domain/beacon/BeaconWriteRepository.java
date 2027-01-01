package com.moduta.station.domain.beacon;

import com.moduta.station.domain.beacon.BeaconReadRepository.Result;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-STN-04·08·10 비콘 점검과 설치 변경. 호출자가 지점 잠금과 트랜잭션을 관리한다. */
@Repository
@RequiredArgsConstructor
public class BeaconWriteRepository {
    private final JdbcClient jdbc;

    public Optional<String> stationOf(String inspectionId) {
        return jdbc.sql("select station_id from beacon_inspection where inspection_id=:id")
                .param("id", inspectionId)
                .query(String.class)
                .optional();
    }

    public Optional<Result> close(String site, String inspectionId, String resolution, String memo, String actor) {
        return jdbc.sql("""
 update beacon_inspection set status='CLOSED',resolution=:resolution,memo=:memo,closed_by=:actor,
 closed_at=greatest(received_at,clock_timestamp()) where station_id=:site and inspection_id=:id and status='OPEN'
 returning inspection_id,status,resolution,closed_at
 """)
                .param("id", inspectionId)
                .param("site", site)
                .param("resolution", resolution)
                .param("memo", memo)
                .param("actor", actor)
                .query(Result.class)
                .optional();
    }

    public List<String> pending(@Nullable String site) {
        return jdbc.sql("""
 select d.event_body::text from deferred_event d where d.event_type='EV-RNT-09' and d.status='PENDING'
 and (cast(:site as varchar) is null or d.reported_station_id=:site)
 and (exists(select 1 from station s where s.station_id=d.reported_station_id)
 or exists(select 1 from tenant_snapshot where current_status='ENDED'))
 order by d.created_at,d.event_id
 """).param("site", site).query(String.class).list();
    }

    public boolean alreadyHandledOrChanged(UUID id, String message) {
        return jdbc.sql("""
                select exists(select 1 from deferred_event
                    where event_id=:id and (status<>'PENDING' or event_body<>cast(:body as jsonb)))
                """)
                .param("id", id)
                .param("body", message)
                .query(Boolean.class)
                .single();
    }

    public Optional<Boolean> insertInspection(
            String inspection,
            String site,
            LocalDate date,
            String issue,
            int count,
            String evidence,
            OffsetDateTime now) {
        return jdbc.sql("""
 insert into beacon_inspection(inspection_id,station_id,inspection_date,issue_type,case_count,evidence,received_at,is_prior_open)
 values(:id,:site,:date,:issue,:count,cast(:evidence as jsonb),:at,
 exists(select 1 from beacon_inspection where station_id=:site and status='OPEN'))
 on conflict (station_id,inspection_date) do nothing returning is_prior_open
 """)
                .param("id", inspection)
                .param("site", site)
                .param("date", date)
                .param("issue", issue)
                .param("count", count)
                .param("evidence", evidence)
                .param("at", now)
                .query(Boolean.class)
                .optional();
    }

    public void resolveDeferred(UUID id, String result) {
        jdbc.sql("""
 update deferred_event set status=:result,resolved_at=clock_timestamp()
 where event_id=:id and status='PENDING' and event_type='EV-RNT-09'
 """).param("id", id).param("result", result).update();
    }

    public void defer(
            UUID id,
            String region,
            String site,
            @Nullable LocalDate day,
            String message,
            boolean terminal,
            String reason) {
        jdbc.sql("""
 insert into deferred_event(event_id,event_type,reported_region,reported_station_id,inspection_date,event_body,failure_reason,status,resolved_at)
 values(:id,'EV-RNT-09',:region,:site,:day,cast(:body as jsonb),:reason,:state,case when :terminal then clock_timestamp() end)
 on conflict(event_id) do update set status=excluded.status,resolved_at=excluded.resolved_at,failure_reason=excluded.failure_reason
 where deferred_event.status='PENDING' and deferred_event.event_type='EV-RNT-09' and excluded.status='UNPROCESSABLE'
 """)
                .param("id", id)
                .param("region", region.isBlank() || region.length() > 10 ? null : region)
                .param("site", site.isBlank() || site.length() > 40 ? null : site)
                .param("day", day)
                .param("body", message)
                .param("reason", reason)
                .param("terminal", terminal)
                .param("state", terminal ? "UNPROCESSABLE" : "PENDING")
                .update();
    }

    public record Device(String beaconId, @Nullable String stationId, boolean removed) {}

    public void install(String site, String id, OffsetDateTime now) {
        jdbc.sql("update beacon set station_id=:site,installed_at=:now where beacon_id=:id")
                .param("site", site)
                .param("now", now)
                .param("id", id)
                .update();
    }

    public void remove(String id, OffsetDateTime now) {
        jdbc.sql("update beacon set removed_at=greatest(installed_at,:now) where beacon_id=:id")
                .param("now", now)
                .param("id", id)
                .update();
    }

    public void closeReplaced(String site, String jobId, OffsetDateTime now) {
        jdbc.sql("""
 update beacon_inspection set status='CLOSED',resolution='REPLACED',closed_by=:job,closed_at=greatest(received_at,:now)
 where station_id=:site and status='OPEN'
 """).param("job", jobId).param("now", now).param("site", site).update();
    }

    public @Nullable Device lockDevice(String id) {
        return jdbc.sql(
                        "select beacon_id, station_id, removed_at is not null as removed from beacon where beacon_id=:id for update")
                .param("id", id)
                .query(Device.class)
                .optional()
                .orElse(null);
    }

    public void register(String id) {
        jdbc.sql("insert into beacon(beacon_id) values(:id) on conflict do nothing")
                .param("id", id)
                .update();
    }
}
