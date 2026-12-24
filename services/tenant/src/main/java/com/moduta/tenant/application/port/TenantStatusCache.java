package com.moduta.tenant.application.port;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** F-TNT-13 Redis 지자체 상태 갱신·복구. 지도 노출 판단에 쓰는 시각은 비어 있어도 키를 보낸다. */
public interface TenantStatusCache {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Snapshot(
            String tenantId,
            String operationStatus,
            Map<String, Boolean> flags,
            long appliedNo,
            long latestChangeNo,
            @Nullable OffsetDateTime firstActivatedAt,
            @Nullable OffsetDateTime endedAt,
            @Nullable OffsetDateTime cleanupCompletedAt) {}

    /** 변경 번호를 비교할 수 없으면 저장하지 않고, 원본을 다시 읽은 뒤 초기화할 때 쓸 일회성 번호를 돌려준다. */
    Optional<UUID> update(Snapshot snapshot);

    void initialize(Snapshot reloaded, UUID attempt);
}
