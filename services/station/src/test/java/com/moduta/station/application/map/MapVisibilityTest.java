package com.moduta.station.application.map;

import static com.moduta.common.core.testing.TestNumbers.SEOUL;
import static com.moduta.station.domain.StationErrorCode.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.port.TenantQuery;
import com.moduta.station.application.port.TenantStatusCache;
import com.moduta.station.domain.StationErrorCode;
import com.moduta.station.domain.copy.TenantSnapshotRepository;
import com.moduta.station.domain.copy.TenantSnapshotRepository.StatusVersion;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-STN-01 시민 지도에서 대여소 찾기. Redis 참고값과 원본 대조의 경계. */
class MapVisibilityTest {
    private final TenantStatusCache cache = mock();
    private final TenantQuery tenant = mock();
    private final TenantSnapshotRepository snapshots = mock();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-23T04:00:00Z"), ZoneOffset.UTC);
    private final MapVisibility visibility =
            new MapVisibility(cache, tenant, snapshots, DeploymentNames.region("station", SEOUL), clock);
    private final JsonMapper json = JsonMapper.builder().build();

    private ObjectNode status(String value, boolean visible) {
        var data = json.createObjectNode()
                .put("tenantId", "001")
                .put("operationStatus", value)
                .put("appliedNo", 3)
                .put("latestChangeNo", 4)
                .put("firstActivatedAt", "2026-12-18T14:00:00+09:00")
                .putNull("cleanupCompletedAt");
        data.putObject("flags").put("isMapVisible", visible);
        return data;
    }

    @Test
    @DisplayName("F-STN-01 요청마다 다시 확인하고 종료 예고만으로 반납 전용으로 바꾸지 않는다")
    void rereadsCurrentStatus() {
        var active = status("ACTIVE", true);
        active.putObject("reservation").put("targetStatus", "ENDED").put("effectiveAt", "2026-12-23T13:00:01+09:00");
        when(cache.find("001"))
                .thenReturn(Optional.of(active))
                .thenReturn(Optional.of(status("PAUSED", true)))
                .thenReturn(Optional.of(status("ENDED", true)));
        assertThat(visibility.execute(false)).isEqualTo("NORMAL");
        assertThat(visibility.execute(false)).isEqualTo("SUSPENDED_RETURN_ONLY");
        assertThat(visibility.execute(true)).isEqualTo("ENDED_RETURN_ONLY");
        verifyNoInteractions(tenant);
    }

    @ParameterizedTest
    @CsvSource({"REGISTERED,false,false", "READY,false,false", "ENDED,false,false", "ENDED,true,true"})
    @DisplayName("F-STN-01 E1·E2 등록 대기·준비·미활성 종료·정리 완료 지역의 상세도 비공개다")
    void hidesRegion(String value, boolean activated, boolean cleaned) {
        var data = status(value, false);
        if (!activated) data.putNull("firstActivatedAt");
        if (cleaned) data.put("cleanupCompletedAt", "2026-12-22T14:00:00+09:00");
        when(cache.find("001")).thenReturn(Optional.of(data));
        expect(false, STN_MAP_HIDDEN);
        expect(true, STN_PUBLIC_STATION_NOT_FOUND);
        verifyNoInteractions(tenant);
    }

    @ParameterizedTest
    @CsvSource({"conflict", "missing", "stale", "differentRegion", "due", "invalidTime", "held", "storedDue"})
    @DisplayName("F-STN-01 E3 누락·모순·지연·관할 오류는 현재 상태를 한 번만 확인한다")
    void confirmsWhenCacheCannotDecide(String reason) {
        var data = status("ACTIVE", true);
        switch (reason) {
            case "conflict" -> data.putObject("flags").put("isMapVisible", false);
            case "missing" -> data.remove("flags");
            case "stale" -> data.put("appliedNo", 2);
            case "differentRegion" -> data.put("tenantId", "002");
            case "due" -> data.putObject("reservation").put("effectiveAt", "2026-12-23T13:00:00+09:00");
            case "invalidTime" -> data.putObject("reservation").put("effectiveAt", "yesterday");
            default -> {}
        }
        var stored = new StatusVersion(
                "ACTIVE", 3, 4, reason.equals("storedDue") ? OffsetDateTime.now(clock) : null, reason.equals("held"));
        when(snapshots.statusVersion()).thenReturn(Optional.of(stored));
        when(cache.find("001")).thenReturn(Optional.of(data));
        when(tenant.status(null))
                .thenReturn(status("PAUSED", true).put("appliedNo", 5).put("latestChangeNo", 5));
        assertThat(visibility.execute(false)).isEqualTo("SUSPENDED_RETURN_ONLY");
        verify(tenant).status(null);
    }

    @Test
    @DisplayName("F-STN-01 E3 활성 지역에 실제 종료 시각이 있으면 원본을 대조하고 같은 모순은 공개하지 않는다")
    void rejectsContradictoryEnd() {
        var contradictory = status("ACTIVE", true).put("endedAt", "2026-12-20T13:00:00+09:00");
        when(cache.find("001")).thenReturn(Optional.of(contradictory));
        when(tenant.status(null)).thenReturn(contradictory);
        expect(false, STN_MAP_UNAVAILABLE);
        verify(tenant).status(null);
    }

    @Test
    @DisplayName("F-STN-01 E3 Redis 미적재 시 원본까지 불명확하면 이전 사본으로 공개하지 않는다")
    void failsClosed() {
        when(snapshots.statusVersion()).thenReturn(Optional.of(new StatusVersion("ACTIVE", 3, 4, null, false)));
        when(tenant.status(null))
                .thenReturn(status("ENDED", true).put("appliedNo", 2))
                .thenReturn(status("ACTIVE", false))
                .thenThrow(new BusinessException(STN_TENANT_UNAVAILABLE));
        expect(false, STN_MAP_UNAVAILABLE);
        expect(false, STN_MAP_UNAVAILABLE);
        expect(true, STN_MAP_UNAVAILABLE);
        verify(tenant, times(3)).status(null);
    }

    private void expect(boolean detail, StationErrorCode code) {
        assertThatThrownBy(() -> visibility.execute(detail))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(code));
    }
}
