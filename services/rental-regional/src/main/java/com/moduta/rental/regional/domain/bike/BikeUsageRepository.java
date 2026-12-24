package com.moduta.rental.regional.domain.bike;

import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 자전거 이용 정보와 이용 상태 변경 이력(ERD 3.11, 3.13). */
@Repository
@RequiredArgsConstructor
public class BikeUsageRepository {

    private final JdbcClient jdbc;

    /** 이용 정보가 없는 자전거면 미배치로 만들고 현재 대여소는 비운다. 이력도 남긴다. */
    public void createIfAbsent(String bikeNo, OffsetDateTime now) {
        int created = jdbc.sql("""
                INSERT INTO bike_usage (bike_no, usage_status, state_changed_at) VALUES (:bikeNo, 'UNPLACED', :now)
                ON CONFLICT (bike_no) DO NOTHING
                """).param("bikeNo", bikeNo).param("now", now).update();
        if (created == 1) {
            jdbc.sql("""
                    INSERT INTO bike_usage_history (bike_no, to_status, cause_type, changed_at)
                    VALUES (:bikeNo, 'UNPLACED', 'REGISTERED', :now)
                    """).param("bikeNo", bikeNo).param("now", now).update();
        }
    }

    /** 이용 정보를 잠그고, 대기 중이면 놓여 있는 대여소를 돌려준다. */
    public Optional<String> lockAndFindIdleStation(String bikeNo) {
        return jdbc.sql("""
                SELECT CASE WHEN usage_status = 'IDLE' THEN current_station_id END
                FROM bike_usage WHERE bike_no = :bikeNo
                FOR UPDATE
                """)
                .param("bikeNo", bikeNo)
                .query((rs, row) -> Optional.ofNullable(rs.getString(1)))
                .single();
    }
}
