package com.moduta.station.domain.station;

import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-STN-06·07 재고 반영과 보류 복구, 운영 준비 현황 조회. */
@Repository
@RequiredArgsConstructor
public class StationStockRepository {
    private final JdbcClient jdbc;

    public record Stock(long version, int count, boolean confirmed) {}

    public Optional<Stock> lockStock(String site) {
        return jdbc.sql(
                        "select coalesce(stock_revision,0),available_count,is_recounted from station_inventory where station_id=? for update")
                .param(site)
                .query((r, i) -> new Stock(r.getLong(1), r.getInt(2), r.getBoolean(3)))
                .optional();
    }

    public void supersede(UUID eventId) {
        jdbc.sql(
                        "update deferred_event set status='SUPERSEDED',resolved_at=clock_timestamp() where event_id=? and event_type='EV-RNT-05' and status='PENDING' and failure_reason in ('MISSING','WRITE_FAILED')")
                .param(eventId)
                .update();
    }

    public void deferStock(
            UUID eventId,
            String tenant,
            String site,
            long version,
            String raw,
            boolean missing,
            int oldCount,
            String reason) {
        jdbc.sql("""
 insert into deferred_event(event_id,event_type,reported_region,reported_station_id,stock_revision,event_body,previous_count,failure_reason)
 values(?,'EV-RNT-05',?,?,?,cast(? as jsonb),case when ? then null else ? end,?) on conflict do nothing
 """)
                .params(eventId, tenant, site, version, raw, missing, oldCount, reason)
                .update();
    }

    public void markConflict(long version, String site) {
        jdbc.sql("update station_inventory set conflict_revision=? where station_id=?")
                .params(version, site)
                .update();
    }

    public void confirm(long version, String site) {
        jdbc.sql(
                        "update station_inventory set is_recounted=true,conflict_revision=null,required_revision=case when required_revision>? then required_revision end where station_id=?")
                .params(version, site)
                .update();
    }

    public void apply(long version, int count, boolean resend, OffsetDateTime changed, String site) {
        jdbc.sql("""
 update station_inventory set stock_revision=?,available_count=?,is_recounted=?,stock_changed_at=?,applied_at=clock_timestamp(),conflict_revision=null,
 required_revision=case when required_revision>? then required_revision end where station_id=?
 """).params(version, count, resend, changed, version, site).update();
    }

    public void resolve(UUID eventId, String site, long version) {
        jdbc.sql("""
 update deferred_event set status=case when event_id=? then 'APPLIED' else 'SUPERSEDED' end,resolved_at=clock_timestamp()
 where reported_station_id=? and event_type='EV-RNT-05' and status='PENDING' and stock_revision<=?
 """).params(eventId, site, version).update();
    }

    public void requireRevision(long version, String site) {
        jdbc.sql(
                        "update station_inventory set required_revision=greatest(required_revision,?) where station_id=? and (stock_revision is null or stock_revision<?)")
                .params(version, site, version)
                .update();
    }

    public void deferFailure(
            UUID eventId,
            String region,
            String site,
            long version,
            String raw,
            String reason,
            String status,
            boolean terminal) {
        jdbc.sql("""
 insert into deferred_event(event_id,event_type,reported_region,reported_station_id,stock_revision,event_body,failure_reason,status,resolved_at)
 values(?,'EV-RNT-05',nullif(?,''),nullif(?,''),nullif(?,0),cast(? as jsonb),?,?,case when ? then clock_timestamp() end) on conflict do nothing
 """)
                .params(eventId, region, site, version, raw, reason, status, terminal)
                .update();
    }

    public List<String> pending(@Nullable String site) {
        return jdbc.sql("""
 select d.event_body::text from deferred_event d join station_inventory i on i.station_id=d.reported_station_id
 where d.event_type='EV-RNT-05' and d.status='PENDING' and d.failure_reason in ('MISSING','WRITE_FAILED')
 and (cast(:site as varchar) is null or d.reported_station_id=:site)
 order by d.stock_revision desc,d.created_at,d.event_id
""").param("site", site).query(String.class).list();
    }

    public record Readiness(int operating, int available, int delayed) {}

    public Readiness readiness() {
        return jdbc.sql("""
 select count(*),count(*) filter(where not delayed and available_count>0), count(*) filter(where delayed)
 from (select i.available_count, i.station_id is null or i.conflict_revision is not null or i.required_revision is not null as delayed
 from station s left join station_inventory i using(station_id)
 where s.status='OPERATING' and exists(select 1 from beacon b where b.station_id=s.station_id and b.installed_at is not null and b.removed_at is null)) eligible
 """)
                .query((r, i) -> new Readiness(r.getInt(1), r.getInt(2), r.getInt(3)))
                .single();
    }
}
