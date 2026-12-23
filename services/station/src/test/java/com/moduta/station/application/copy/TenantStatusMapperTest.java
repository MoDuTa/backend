package com.moduta.station.application.copy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.station.domain.copy.TenantSnapshot.Kind;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-12 지자체 상태·정보 변경 반영. 통지와 원본에서 쓰는 번호와 시각을 검증한다. */
class TenantStatusMapperTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PAYLOAD = """
            {"tenantId":"001","operationStatus":"ACTIVE","appliedNo":3,
             "appliedAt":"2026-12-21T10:00:00+09:00","checkedAt":"2026-12-21T12:00:00+09:00","latestChangeNo":5,"reservation":null,
             "flags":{"isSelectable":true,"isMapVisible":true,"isPurchaseAllowed":true,"isRentalAllowed":true,
             "isPolicySaveAllowed":true,"isAccountManageAllowed":true,"isAssetRegistrationAllowed":true}}
            """;

    @Test
    @DisplayName("F-STN-12 E2 상태 원본의 현재 적용 번호, 최신 변경 번호와 실제 시각을 구분한다")
    void acceptsSource() {
        var source = TenantStatusMapper.status(JSON.readTree(PAYLOAD), true);
        assertThat(source.kind()).isEqualTo(Kind.SOURCE);
        assertThat(source.changeNo()).isEqualTo(5);
        assertThat(source.current().appliedNo()).isEqualTo(3);
        assertThat(source.current().appliedAt()).isEqualTo(Instant.parse("2026-12-21T01:00:00Z"));
        assertThat(source.reservation()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "READY"})
    @DisplayName("F-STN-12 수락·준비 전환 APPLY는 앞서 등록한 종료 예정을 유지한다")
    void keepsPendingEndOnTransition(String status) {
        var change = TenantStatusMapper.status(transition(status, "ENDED"), false);
        assertThat(change.closedReservationNo()).isNull();
        assertThat(change.reservation()).isNotNull();
        assertThat(change.reservation().reservationNo()).isEqualTo(2);
        assertThat(change.reservation().status()).isEqualTo("ENDED");
    }

    @Test
    @DisplayName("F-STN-12 E1 수락 APPLY에 남은 중지 예정은 허용하지 않는다")
    void rejectsPauseOnAcceptance() {
        var event = transition("ACTIVE", "PAUSED");
        assertThatThrownBy(() -> TenantStatusMapper.status(event, false)).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("F-STN-12 E1 운영 중지 적용은 닫힌 예약 번호가 누락돼도 종료 예정을 남길 수 없다")
    void rejectsRemainingEndOnPause() {
        var event = transition("PAUSED", "ENDED");
        assertThatThrownBy(() -> TenantStatusMapper.status(event, false)).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("F-STN-12 E1 판정값 누락·적용 번호 역전·종료 시각 누락은 저장 전에 원본 대조로 돌린다")
    void rejectsIncompleteSource() {
        var data = JSON.readTree(PAYLOAD);
        assertThatThrownBy(() -> TenantStatusMapper.status(data, false)).isInstanceOf(BusinessException.class);
        for (String invalid : new String[] {
            PAYLOAD.replace("isRentalAllowed", "unknown"),
            PAYLOAD.replace("ACTIVE", "ENDED"),
            PAYLOAD.replace("No\":5", "No\":2"),
            PAYLOAD.replace("No\":5", "No\":9007199254740992")
        }) {
            assertThatThrownBy(() -> TenantStatusMapper.status(JSON.readTree(invalid), true))
                    .isInstanceOf(BusinessException.class);
        }
    }

    private static JsonNode transition(String status, String targetStatus) {
        boolean active = status.equals("ACTIVE");
        boolean paused = targetStatus.equals("PAUSED");
        return JSON.readTree(
                """
                {"tenantId":"001","changeType":"APPLY","operationStatus":"%s","appliedNo":3,"changeNo":3,
                 "previousAppliedNo":1,"appliedAt":"2026-12-21T10:00:00+09:00","closedReservationNo":null,
                 "flags":{"isSelectable":%b,"isMapVisible":%b,"isPurchaseAllowed":%b,"isRentalAllowed":%b,
                 "isPolicySaveAllowed":true,"isAccountManageAllowed":true,"isAssetRegistrationAllowed":true},
                 "reservation":{"reservationNo":2,"targetStatus":"%s","effectiveAt":"2026-12-22T10:00:00+09:00",
                 "flags":{"isSelectable":false,"isMapVisible":%b,"isPurchaseAllowed":false,"isRentalAllowed":false,
                 "isPolicySaveAllowed":false,"isAccountManageAllowed":%b,"isAssetRegistrationAllowed":%b}}}
                """.formatted(status, active, active, active, active, targetStatus, active, paused, paused));
    }
}
