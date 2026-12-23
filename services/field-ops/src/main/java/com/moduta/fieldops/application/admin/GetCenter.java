package com.moduta.fieldops.application.admin;

import com.moduta.fieldops.application.admin.dto.AdminResult.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-01 센터 상세와 이관 대기 현황을 같은 시점에서 조회한다. */
@Service
@RequiredArgsConstructor
public class GetCenter {
    private final CenterAssignments centers;
    private final JdbcClient jdbc;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail execute(String id) {
        var c = centers.get(id, false);
        var stations = jdbc.sql(
                        "select station_id,status,is_transfer_pending from station_copy where center_id=? order by station_id")
                .param(id)
                .query(Station.class)
                .list();
        var drivers = jdbc.sql(
                        "select driver_id,driver_name,active_session_id is not null as is_working,normal_load,broken_load from driver where center_id=? order by driver_id")
                .param(id)
                .query(Member.class)
                .list();
        return new Detail(
                id,
                c.centerName(),
                c.address(),
                c.latitude(),
                c.longitude(),
                c.useStatus(),
                centers.regions(id),
                stations,
                drivers);
    }
}
