package com.moduta.fieldops.application.admin;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.fieldops.application.admin.dto.AdminResult.*;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-01 센터별 집계를 각각 계산하여 기사 수와 대여소 수가 서로 곱해지지 않게 한다. */
@Service
@RequiredArgsConstructor
public class ListCenters {
    private final JdbcClient jdbc;

    @Transactional(readOnly = true)
    public List<Summary> execute(@Nullable String useStatus) {
        if (useStatus != null && !List.of("ENABLED", "DISABLED").contains(useStatus))
            throw new BusinessException(FOP_INVALID_INPUT);
        return jdbc.sql("""
                select c.center_id,c.center_name,c.address,c.latitude,c.longitude,c.use_status,
                coalesce(r.regions,0) as region_count,coalesce(s.stations,0) as station_count,
                coalesce(d.drivers,0) as driver_count,coalesce(d.working,0) as working_driver_count,
                coalesce(d.drivers,0)*15 as load_capacity,coalesce(d.normal,0) as normal_load,coalesce(d.broken,0) as broken_load
                from center_copy c
                left join (select center_id,count(*) regions from center_region group by center_id) r using(center_id)
                left join (select center_id,count(*) stations from station_copy group by center_id) s using(center_id)
                left join (select center_id,count(*) drivers,count(active_session_id) working,
                sum(normal_load) normal,sum(broken_load) broken from driver group by center_id) d using(center_id)
                where (:status::text is null or c.use_status=:status) order by c.center_id
                """).param("status", useStatus).query(Summary.class).list();
    }
}
