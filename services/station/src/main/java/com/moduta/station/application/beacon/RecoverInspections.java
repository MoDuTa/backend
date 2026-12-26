package com.moduta.station.application.beacon;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

/** F-STN-08 등록 커밋 직후 해당 지점의 보류 건을 복구한다. 기존 일일 대조 시 중단된 복구도 이어 간다. */
@Service
@RequiredArgsConstructor
public class RecoverInspections {
    public record Registered(String stationId) {}

    private final JdbcClient jdbc;
    private final ReceiveInspection receive;

    @TransactionalEventListener
    void afterRegistration(Registered event) {
        execute(event.stationId());
    }

    public void execute(@Nullable String site) {
        var pending = jdbc.sql("""
 select d.event_body::text from deferred_event d where d.event_type='EV-RNT-09' and d.status='PENDING'
 and (cast(:site as varchar) is null or d.reported_station_id=:site)
 and (exists(select 1 from station s where s.station_id=d.reported_station_id)
 or exists(select 1 from tenant_snapshot where current_status='ENDED'))
 order by d.created_at,d.event_id
 """).param("site", site).query(String.class).list();
        pending.forEach(receive::execute);
    }
}
