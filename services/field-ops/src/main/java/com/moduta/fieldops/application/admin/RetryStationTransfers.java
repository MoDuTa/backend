package com.moduta.fieldops.application.admin;

import com.moduta.fieldops.domain.area.StationTransfers;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-01·09 첫 스캔 때문에 보류했던 방문을 최신 권역으로 다시 판정한다(D-FOP-35). */
@Service
@RequiredArgsConstructor
public class RetryStationTransfers {
    private final JdbcClient jdbc;
    private final StationTransfers transfers;

    @Transactional
    public void execute() {
        transfers.lockRegions(false);
        var ids = jdbc.sql("""
                select s.station_id from station_copy s
                where s.is_transfer_pending and (
                    not exists (select 1 from visit v where v.station_id=s.station_id and v.status in ('PLANNED','WORKING'))
                    or exists (
                        select 1 from visit v where v.station_id=s.station_id and v.status='PLANNED'
                        and not exists (select 1 from scan q where q.visit_id=v.visit_id and q.status='PROCESSING')
                        and not exists (select 1 from not_found_report nf where nf.visit_id=v.visit_id and nf.status='PROCESSING')
                    )
                )
                order by s.station_id for update of s skip locked
                """).query(String.class).list();
        for (int i = 0; i < ids.size(); i += 500) {
            transfers.refresh(ids.subList(i, Math.min(i + 500, ids.size())), null);
        }
    }
}
