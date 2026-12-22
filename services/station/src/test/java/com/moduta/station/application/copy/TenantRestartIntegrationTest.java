package com.moduta.station.application.copy;

import static com.moduta.common.core.user.UserRole.TENANT_GENERAL;
import static com.moduta.station.domain.StationErrorCode.STN_TENANT_UNAVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.station.application.port.TenantQuery;
import com.moduta.station.application.station.ChangeStation;
import com.moduta.station.application.station.dto.ChangeStationCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-STN-02·12 재시작 시 이전 실행에서 남은 사본만으로 일반 변경을 허용하지 않는다. */
@IntegrationTest
@SpringBootTest
class TenantRestartIntegrationTest {
    private static final String STATION = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String ADMIN = "0193d4e7-1da0-7fa4-a501-f4c7b1632010";

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    ApplyTenantSnapshot snapshots;

    @Autowired
    ChangeStation change;

    @MockitoBean
    TenantQuery tenant;

    @Test
    @DisplayName("F-STN-02·12 재시작 후 원본 조회 실패·번호 불일치·롤백 시 변경을 보류하고 대조 커밋 후 재개한다")
    void waitsForCommittedReconciliation() {
        var active = (ObjectNode) json.readTree("""
                {"tenantId":"001","operationStatus":"ACTIVE","appliedNo":3,"latestChangeNo":5,
                 "appliedAt":"2026-12-19T11:00:00+09:00","checkedAt":"2026-12-19T12:00:00+09:00",
                 "reservation":null,"flags":{"isSelectable":true,"isMapVisible":true,"isPurchaseAllowed":true,
                 "isRentalAllowed":true,"isPolicySaveAllowed":true,"isAccountManageAllowed":true,
                 "isAssetRegistrationAllowed":true}}
                """);
        seedExistingStation(active);
        assertThat(snapshots.hasReconciledStatus()).isFalse();
        when(tenant.status(null))
                .thenThrow(new BusinessException(STN_TENANT_UNAVAILABLE))
                .thenReturn(active);
        assertThatThrownBy(() -> correct(1))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(STN_TENANT_UNAVAILABLE));
        assertThat(jdbc.sql("SELECT station_version FROM station")
                        .query(Long.class)
                        .single())
                .isOne();

        snapshots.execute(active.deepCopy().put("latestChangeNo", 4), true);
        snapshots.execute(active.deepCopy().put("appliedNo", 2), true);
        snapshots.execute(active.deepCopy().put("operationStatus", "PAUSED"), true);
        assertThat(snapshots.hasReconciledStatus()).isFalse();
        transaction.executeWithoutResult(tx -> {
            snapshots.execute(active, true);
            assertThat(snapshots.hasReconciledStatus()).isFalse();
            tx.setRollbackOnly();
        });
        assertThat(snapshots.hasReconciledStatus()).isFalse();

        assertThat(correct(1)).isEqualTo(2);
        assertThat(snapshots.hasReconciledStatus()).isTrue();
        assertThat(correct(2)).isEqualTo(2);
        verify(tenant, times(2)).status(null);
    }

    private void seedExistingStation(ObjectNode active) {
        jdbc.sql("""
                INSERT INTO admin_area (district_code, admin_dong_code, district_name, admin_dong_name, is_active)
                VALUES ('11110', '1111051500', '종로구', '청운효자동', true)
                """).update();
        jdbc.sql("""
                INSERT INTO station (station_id, station_name, address, latitude, longitude, district_code,
                                     admin_dong_code, rack_count, status)
                VALUES (:id, '가람역', '가람로 12', 37.5665, 126.978, '11110', '1111051500', 12, 'OPERATING')
                """).param("id", STATION).update();
        // 상태 통지로 사본을 채워도 이 인스턴스의 원본 대조는 아직 끝나지 않았다.
        snapshots.execute(
                active.deepCopy().put("changeType", "APPLY").put("changeNo", 3).put("previousAppliedNo", 2), false);
        snapshots.execute(
                active.deepCopy().put("changeType", "CANCEL").put("changeNo", 5).put("closedReservationNo", 4), false);
    }

    private long correct(long version) {
        var command = ChangeStationCommand.builder()
                .expectedStationVersion(version)
                .reason("거치대 확인")
                .rackCount(15)
                .build();
        return change.execute(STATION, command, ADMIN, TENANT_GENERAL).getStationVersion();
    }
}
