package com.moduta.tenant.application.tenant;

import com.moduta.tenant.application.port.TenantStatusCache;
import com.moduta.tenant.domain.tenant.TenantQueries;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/** F-TNT-13 Redis 지자체 상태 갱신·복구. 변경 직후와 정기 대조 모두 재시도마다 원본을 읽는다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class RefreshTenantStatus {
    private static final int MAX_ATTEMPTS = 3;
    private final TenantQueries queries;
    private final TenantStatusCache cache;

    /** 상태나 지도 노출을 변경한 트랜잭션에서 발행한다. */
    public record Changed(String tenantId) {}

    public void execute(@Nullable String tenantId) {
        List<String> pending = tenantId == null ? null : List.of(tenantId);
        // 장애 지역의 재시도를 기다리기 전에 다른 지역부터 반영한다.
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(250L * attempt);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("지자체 상태 갱신 중단, 다음 대조에서 복구할 지역 {}", pending);
                    return;
                }
            }
            if (pending == null) {
                try {
                    pending = queries.tenantIds();
                } catch (DataAccessException e) {
                    if (attempt == MAX_ATTEMPTS - 1) log.warn("지자체 목록 조회 실패, 다음 대조에서 전체 복구", e);
                    continue;
                }
            }
            List<String> failed = new ArrayList<>();
            for (var id : pending) {
                try {
                    update(id);
                } catch (RuntimeException e) {
                    failed.add(id);
                    if (attempt == MAX_ATTEMPTS - 1) log.warn("지자체 상태 갱신 실패, 다음 대조에서 복구할 지역 {}", id, e);
                }
            }
            if (failed.isEmpty()) return;
            pending = failed;
        }
    }

    private void update(String id) {
        cache.update(snapshot(id)).ifPresent(attempt -> cache.initialize(snapshot(id), attempt));
    }

    private TenantStatusCache.Snapshot snapshot(String id) {
        var view = queries.status(id, null);
        var applied = view.applied();
        var end = view.end();
        var flags = GetTenantStatus.appliedFlags(applied.status(), applied.first() != null && end.cleaned() == null);
        return new TenantStatusCache.Snapshot(
                id,
                applied.status(),
                new TreeMap<>(flags),
                applied.no(),
                view.latest(),
                koreanTime(applied.first()),
                koreanTime(end.endedAt()),
                koreanTime(end.cleaned()));
    }

    private static @Nullable OffsetDateTime koreanTime(@Nullable Instant instant) {
        return instant == null ? null : instant.atZone(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
