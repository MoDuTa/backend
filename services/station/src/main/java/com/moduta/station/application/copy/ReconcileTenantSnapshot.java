package com.moduta.station.application.copy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.station.application.port.TenantQuery;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/** F-STN-12 지자체 상태·정보 변경 반영. 두 원본을 독립적으로 조회한 뒤 각각 저장한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReconcileTenantSnapshot {
    private final TenantQuery tenant;
    private final ApplyTenantSnapshot status;
    private final ApplyTenantName name;

    public void execute(boolean includeName) {
        try {
            status.execute(tenant.status(null), true);
        } catch (BusinessException | RemoteCallException e) {
            log.warn("지자체 상태 대조 실패. 기존 상태와 등록 차단을 유지합니다.");
        }
        if (!includeName) {
            return;
        }
        try {
            JsonNode data = tenant.information();
            JsonNode tenants = data.path("tenants");
            if (!data.path("totalCount").isIntegralNumber()
                    || data.path("totalCount").asLong() != 1
                    || !tenants.isArray()
                    || tenants.size() != 1) {
                log.warn("지자체 이름 대조 건수 불일치. 기존 이름을 유지합니다.");
                return;
            }
            name.execute(tenants.path(0), true);
        } catch (BusinessException | RemoteCallException e) {
            log.warn("지자체 이름 대조 실패. 기존 이름을 유지합니다.");
        }
    }
}
