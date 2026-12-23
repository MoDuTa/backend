package com.moduta.fieldops.application.admin;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_DRIVER_BUSY;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_DRIVER_NOT_ASSIGNABLE;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_DRIVER_NOT_FOUND;

import com.moduta.common.core.error.BusinessException;
import com.moduta.fieldops.application.admin.dto.AdminResult.*;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-02 기사 행에서 세션 시작·스캔 예약·중지 잠금과 소속 변경을 직렬화한다. */
@Service
@RequiredArgsConstructor
public class AssignDriver {
    private final JdbcClient jdbc;
    private final CenterAssignments centers;
    private final AssignmentAudit audit;

    private record State(@Nullable String centerId, String accountStatus, String lockStatus) {}

    @Transactional
    public Assigned execute(String driver, String center, String actor) {
        centers.get(center, true);
        var current = jdbc.sql("select center_id,account_status,lock_status from driver where driver_id=? for update")
                .param(driver)
                .query(State.class)
                .optional()
                .orElseThrow(() -> new BusinessException(FOP_DRIVER_NOT_FOUND));
        if (!current.accountStatus().equals("ACTIVE") || !current.lockStatus().equals("NORMAL"))
            throw new BusinessException(FOP_DRIVER_NOT_ASSIGNABLE);
        if (!Objects.equals(current.centerId(), center)) {
            int changed = jdbc.sql("""
                    update driver set center_id=? where driver_id=? and account_status='ACTIVE' and lock_status='NORMAL'
                    and active_session_id is null and normal_load=0 and broken_load=0 and pending_load=0
                    and not exists (select 1 from carried_bike b where b.driver_id=driver.driver_id)
                    and not exists (select 1 from driver_session s where s.driver_id=driver.driver_id and s.status='ACTIVE')
                    """).params(center, driver).update();
            if (changed != 1) throw new BusinessException(FOP_DRIVER_BUSY);
            audit.record(actor, "DRIVER", driver, current.centerId(), center);
        }
        return new Assigned(driver, center);
    }
}
