package com.moduta.station.application.map;

import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.station.application.port.TenantQuery;
import com.moduta.station.application.port.TenantStatusCache;
import com.moduta.station.domain.copy.TenantSnapshotRepository;
import com.moduta.station.domain.copy.TenantSnapshotRepository.StatusVersion;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/** F-STN-01 시민 지도에서 대여소 찾기. 지도·검색·상세 요청마다 지역 공개 여부를 확인한다. */
@Service
@RequiredArgsConstructor
public class MapVisibility {
    private final TenantStatusCache cache;
    private final TenantQuery tenant;
    private final TenantSnapshotRepository snapshots;
    private final DeploymentNames deployment;
    private final Clock clock;

    public String execute(boolean detail) {
        String region = deployment.tenantId().orElseThrow().value();
        Optional<StatusVersion> version;
        try {
            version = snapshots.statusVersion();
        } catch (DataAccessException ex) {
            throw new BusinessException(STN_MAP_UNAVAILABLE);
        }
        // 종료 예약 시각을 넘겼어도 실제 적용 여부는 Tenant가 확정한다.
        String guide = cache.find(region)
                .flatMap(data -> guide(data, region, version, false))
                .orElseGet(() -> fromSource(region, version));
        if (guide.equals("HIDDEN")) {
            throw new BusinessException(detail ? STN_PUBLIC_STATION_NOT_FOUND : STN_MAP_HIDDEN);
        }
        return guide;
    }

    private String fromSource(String region, Optional<StatusVersion> version) {
        JsonNode data;
        try {
            data = tenant.status(null);
        } catch (BusinessException | RemoteCallException ex) {
            throw new BusinessException(STN_MAP_UNAVAILABLE);
        }
        return guide(data, region, version, true).orElseThrow(() -> new BusinessException(STN_MAP_UNAVAILABLE));
    }

    private Optional<String> guide(JsonNode data, String region, Optional<StatusVersion> version, boolean source) {
        JsonNode id = data.path("tenantId");
        JsonNode visible = data.path("flags").path("isMapVisible");
        JsonNode applied = data.path("appliedNo");
        JsonNode latest = data.path("latestChangeNo");
        if (((source || !id.isMissingNode()) && (!id.isString() || !region.equals(id.asString())))
                || !visible.isBoolean()
                || !validSequence(applied)
                || !validSequence(latest)
                || latest.asLong() < applied.asLong()) return Optional.empty();
        String status = data.path("operationStatus").asString("");
        if (version.isPresent()) {
            var saved = version.get();
            if (applied.asLong() < saved.appliedNo()
                    || latest.asLong() < saved.latestChangeNo()
                    || (applied.asLong() == saved.appliedNo() && !status.equals(saved.currentStatus()))
                    || ("ENDED".equals(saved.currentStatus()) && !"ENDED".equals(status))) return Optional.empty();
            if (!source
                    && (saved.needsReconciliation()
                            || (latest.asLong() == saved.latestChangeNo()
                                    && saved.scheduledAt() != null
                                    && !clock.instant()
                                            .isBefore(saved.scheduledAt().toInstant())))) return Optional.empty();
        }
        try {
            JsonNode reservation = data.path("reservation");
            if (!source
                    && !reservation.isMissingNode()
                    && !reservation.isNull()
                    && !clock.instant()
                            .isBefore(Instant.parse(
                                    reservation.path("effectiveAt").asString("")))) {
                return Optional.empty();
            }
            boolean cleaned = timestampPresent(data.path("cleanupCompletedAt"));
            boolean ended = timestampPresent(data.path("endedAt"));
            if ((cleaned || ended) && !"ENDED".equals(status)) return Optional.empty();
            if ("ENDED".equals(status) && !ended && (source || data.has("endedAt"))) return Optional.empty();
            return switch (status) {
                case "REGISTERED", "READY" -> consistent(visible, false, "HIDDEN");
                case "ACTIVE" -> consistent(visible, true, "NORMAL");
                case "PAUSED" -> consistent(visible, true, "SUSPENDED_RETURN_ONLY");
                case "ENDED" -> {
                    if (!data.has("firstActivatedAt") || !data.has("cleanupCompletedAt")) yield Optional.empty();
                    boolean exposed = timestampPresent(data.path("firstActivatedAt")) && !cleaned;
                    yield consistent(visible, exposed, exposed ? "ENDED_RETURN_ONLY" : "HIDDEN");
                }
                default -> Optional.empty();
            };
        } catch (DateTimeException ex) {
            return Optional.empty();
        }
    }

    private static boolean validSequence(JsonNode value) {
        return value.isIntegralNumber()
                && value.canConvertToLong()
                && value.asLong() > 0
                && value.asLong() <= 9_007_199_254_740_991L;
    }

    private static boolean timestampPresent(JsonNode value) {
        if (value.isMissingNode() || value.isNull()) return false;
        Instant.parse(value.asString(""));
        return true;
    }

    private static Optional<String> consistent(JsonNode visible, boolean expected, String guide) {
        return visible.asBoolean() == expected ? Optional.of(guide) : Optional.empty();
    }
}
