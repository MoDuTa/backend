package com.moduta.station.application.copy;

import static com.moduta.station.domain.StationErrorCode.STN_TENANT_UNAVAILABLE;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.port.EventOutbox;
import com.moduta.station.domain.copy.TenantSnapshotRepository;
import java.time.Clock;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** F-STN-12 지자체 상태·정보 변경 반영. 이름은 상태와 별개로 운영 종료 뒤에도 대조한다. */
@Service
@RequiredArgsConstructor
public class ApplyTenantName {
    private final TenantSnapshotRepository snapshots;
    private final DeploymentNames names;
    private final EventOutbox outbox;
    private final Clock clock;

    @Transactional
    public void execute(JsonNode data, boolean fromSource) {
        String tenantId = names.tenantId().orElseThrow().value();
        JsonNode name = data.path("tenantName");
        if (!tenantId.equals(data.path("tenantId").asString(""))
                || !name.isString()
                || name.asString().isBlank()) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        long number = TenantStatusMapper.sequence(data.path("infoChangeNo"));
        if (snapshots.updateNameAndDetectConflict(name.asString(), number, fromSource)) {
            outbox.append(
                    "EV-STN-03",
                    names.topic("tenant-name-conflict"),
                    tenantId,
                    Map.of("tenantId", tenantId, "infoChangeNo", number),
                    clock.instant());
        }
    }
}
