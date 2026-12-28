package com.moduta.station.application.stock;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

/** F-STN-06 등록 커밋 직후 해당 지점의 보류 건을 복구한다. 기존 일일 대조 시 중단된 복구도 이어 간다. */
@Service
@RequiredArgsConstructor
public class RecoverStock {

    private final JdbcClient jdbc;
    private final ReceiveStock receive;

    @TransactionalEventListener
    void afterRegistration(com.moduta.station.application.beacon.RecoverInspections.Registered event) {
        execute(event.stationId());
    }

    public void execute(@Nullable String site) {
        var pending = jdbc.sql("""
 select d.event_body::text from deferred_event d join station_inventory i on i.station_id=d.reported_station_id
 where d.event_type='EV-RNT-05' and d.status='PENDING' and d.failure_reason in ('MISSING','WRITE_FAILED')
 and (cast(:site as varchar) is null or d.reported_station_id=:site)
 order by d.stock_revision desc,d.created_at,d.event_id
""").param("site", site).query(String.class).list();
        pending.forEach(receive::execute);
    }
}
