package com.moduta.station.application.station;

import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.copy.ApplyTenantSnapshot;
import com.moduta.station.application.port.TenantQuery;
import com.moduta.station.domain.copy.TenantSnapshot;
import com.moduta.station.domain.copy.TenantSnapshot.Current;
import com.moduta.station.domain.copy.TenantSnapshotRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-STN-02·03 지자체 상태는 잠금 전에 원본에서 확인하고, 저장할 때 종료·상태 변경과 직렬화한다. */
@Component
@RequiredArgsConstructor
class StationTenantGuard {
    private final TenantQuery tenant;
    private final ApplyTenantSnapshot apply;
    private final TenantSnapshotRepository snapshots;

    record Approval(String status, long appliedNo, long latestChangeNo) {}

    Approval registration() {
        JsonNode data = source();
        if (!data.path("flags").path("isAssetRegistrationAllowed").asBoolean(false)) {
            throw new BusinessException(STN_REGISTRATION_BLOCKED);
        }
        return new Approval(
                data.path("operationStatus").asString(),
                data.path("appliedNo").asLong(),
                data.path("latestChangeNo").asLong());
    }

    long emergency() {
        JsonNode data = source();
        if (!"PAUSED".equals(data.path("operationStatus").asString("")))
            throw new BusinessException(STN_EMERGENCY_NOT_ALLOWED);
        return data.path("appliedNo").asLong();
    }

    private JsonNode source() {
        JsonNode data = tenant.status(null);
        try {
            apply.execute(data, true);
        } catch (DataAccessException ex) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        return data;
    }

    private TenantSnapshot lock() {
        try {
            return snapshots.lockStatus();
        } catch (DataAccessException ex) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
    }

    void lockForRegistration(Approval approval) {
        TenantSnapshot snapshot = lock();
        Current current = snapshot.current();
        if (current == null) throw new BusinessException(STN_TENANT_UNAVAILABLE);
        if (!current.permitsAssetRegistration()) throw new BusinessException(STN_REGISTRATION_BLOCKED);
        // 예약 교체·취소는 실제 적용 번호를 바꾸지 않아도 등록 허용 여부가 달라질 수 있다.
        if (!current.status().equals(approval.status())
                || current.appliedNo() != approval.appliedNo()
                || snapshot.latestChangeNo() != approval.latestChangeNo())
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
    }

    void lockForChange(@Nullable Long pausedNo) {
        Current current = lock().current();
        if (current != null && "ENDED".equals(current.status())) throw new BusinessException(STN_CHANGE_NOT_ALLOWED);
        if (pausedNo != null
                && (current == null || !"PAUSED".equals(current.status()) || current.appliedNo() != pausedNo))
            throw new BusinessException(STN_EMERGENCY_NOT_ALLOWED);
    }
}
