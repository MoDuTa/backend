package com.moduta.fieldops.application.admin;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_CENTER_NOT_AVAILABLE;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_CENTER_NOT_FOUND;

import com.moduta.common.core.error.BusinessException;
import com.moduta.fieldops.application.admin.dto.AdminResult.*;
import com.moduta.fieldops.domain.area.AreaTable.Region;
import java.math.BigDecimal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-FOP-01·02 센터 상태 확인과 변경 전후 권역 조회. */
@Component
@RequiredArgsConstructor
class CenterAssignments {
    private final JdbcClient jdbc;

    record Center(
            String centerId,
            String centerName,
            String address,
            BigDecimal latitude,
            BigDecimal longitude,
            String useStatus) {}

    Center get(String id, boolean lock) {
        var center = jdbc.sql(
                        "select center_id,center_name,address,latitude,longitude,use_status from center_copy where center_id=?"
                                + (lock ? " for share" : ""))
                .param(id)
                .query(Center.class)
                .optional()
                .orElseThrow(() -> new BusinessException(FOP_CENTER_NOT_FOUND));
        if (lock && !"ENABLED".equals(center.useStatus())) throw new BusinessException(FOP_CENTER_NOT_AVAILABLE);
        return center;
    }

    List<Region> regions(String id) {
        return jdbc.sql(
                        "select region_level,region_code,district_code from center_region where center_id=? order by region_code")
                .param(id)
                .query(Region.class)
                .list();
    }
}
