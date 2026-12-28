package com.moduta.station.application.stock;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.station.domain.station.StationIds;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-06 재고 변경 반영 */
@Service
@RequiredArgsConstructor
public class ReceiveStock {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final DeploymentNames names;

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void execute(String raw) {
        var e = json.readTree(raw);
        var p = e.path("payload");
        String id = e.path("eventId").asString("");
        String tenant = names.tenantId().orElseThrow().value();
        String site = p.path("stationId").asString("");
        var seq = p.path("stockSeq");
        var count = p.path("availableCount");
        if (!StationIds.isRequestKey(id)
                || !"EV-RNT-05".equals(e.path("eventType").asString(""))
                || !e.path("schemaVersion").isIntegralNumber()
                || !"1".equals(e.path("schemaVersion").asString())
                || !tenant.equals(e.path("tenantId").asString(""))
                || !StationIds.isLocal(site, tenant)
                || !seq.isIntegralNumber()
                || !seq.canConvertToLong()
                || seq.asLong() < 1
                || seq.asLong() > 9007199254740991L
                || !count.isIntegralNumber()
                || !count.canConvertToInt()
                || count.asInt() < 0
                || !p.path("isResend").isBoolean()) throw new MessageConversionException("EV-RNT-05 형식 또는 관할 오류");
        OffsetDateTime changed;
        try {
            changed = OffsetDateTime.parse(p.path("changedAt").asString(""));
        } catch (java.time.DateTimeException ex) {
            throw new MessageConversionException("재고 변경 시각 오류", ex);
        }
        long v = seq.asLong();
        int n = count.asInt();
        boolean resend = p.path("isResend").asBoolean();
        var row = jdbc.sql(
                        "select coalesce(stock_revision,0),available_count,is_recounted from station_inventory where station_id=? for update")
                .param(site)
                .query((r, i) -> new Stock(r.getLong(1), r.getInt(2), r.getBoolean(3)))
                .optional();
        var old = row.orElse(new Stock(0, 0, false));
        if (v < old.version() || (v == old.version() && !resend && (old.count() == n || old.confirmed()))) {
            jdbc.sql(
                            "update deferred_event set status='SUPERSEDED',resolved_at=clock_timestamp() where event_id=? and event_type='EV-RNT-05' and status='PENDING' and failure_reason in ('MISSING','WRITE_FAILED')")
                    .param(UUID.fromString(id))
                    .update();
            return;
        }
        if (row.isEmpty() || (v == old.version() && !resend)) {
            jdbc.sql("""
 insert into deferred_event(event_id,event_type,reported_region,reported_station_id,stock_revision,event_body,previous_count,failure_reason)
 values(?,'EV-RNT-05',?,?,?,cast(? as jsonb),case when ? then null else ? end,?) on conflict do nothing
 """)
                    .params(
                            UUID.fromString(id),
                            tenant,
                            site,
                            v,
                            raw,
                            row.isEmpty(),
                            old.count(),
                            row.isEmpty() ? "MISSING" : "CONFLICT")
                    .update();
            if (row.isPresent())
                jdbc.sql("update station_inventory set conflict_revision=? where station_id=?")
                        .params(v, site)
                        .update();
            return;
        }
        if (v == old.version() && n == old.count()) {
            jdbc.sql(
                            "update station_inventory set is_recounted=true,conflict_revision=null,required_revision=case when required_revision>? then required_revision end where station_id=?")
                    .params(v, site)
                    .update();
        } else jdbc.sql("""
 update station_inventory set stock_revision=?,available_count=?,is_recounted=?,stock_changed_at=?,applied_at=clock_timestamp(),conflict_revision=null,
 required_revision=case when required_revision>? then required_revision end where station_id=?
 """).params(v, n, resend, changed, v, site).update();
        jdbc.sql("""
 update deferred_event set status=case when event_id=? then 'APPLIED' else 'SUPERSEDED' end,resolved_at=clock_timestamp()
 where reported_station_id=? and event_type='EV-RNT-05' and status='PENDING' and stock_revision<=?
 """).params(UUID.fromString(id), site, v).update();
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void defer(String raw, boolean terminal) {
        var e = json.readTree(raw);
        var p = e.path("payload");
        String id = e.path("eventId").asString("");
        String site = p.path("stationId").asString("");
        String region = e.path("tenantId").asString("");
        var seq = p.path("stockSeq");
        if (!StationIds.isRequestKey(id)) throw new MessageConversionException("재고 이벤트 번호 누락");
        long v = seq.isIntegralNumber() && seq.canConvertToLong() ? seq.asLong() : 0;
        if (v < 1 || v > 9007199254740991L) v = 0;
        if (region.equals(names.tenantId().orElseThrow().value()) && StationIds.isLocal(site, region) && v > 0) {
            jdbc.sql(
                            "update station_inventory set required_revision=greatest(required_revision,?) where station_id=? and (stock_revision is null or stock_revision<?)")
                    .params(v, site, v)
                    .update();
        }
        jdbc.sql("""
 insert into deferred_event(event_id,event_type,reported_region,reported_station_id,stock_revision,event_body,failure_reason,status,resolved_at)
 values(?,'EV-RNT-05',nullif(?,''),nullif(?,''),nullif(?,0),cast(? as jsonb),?,?,case when ? then clock_timestamp() end) on conflict do nothing
 """)
                .params(
                        UUID.fromString(id),
                        region.isBlank() || region.length() > 10 ? "" : region,
                        site.isBlank() || site.length() > 40 ? "" : site,
                        v,
                        raw,
                        terminal ? "INVALID" : "WRITE_FAILED",
                        terminal ? "UNPROCESSABLE" : "PENDING",
                        terminal)
                .update();
    }

    private record Stock(long version, int count, boolean confirmed) {}
}
