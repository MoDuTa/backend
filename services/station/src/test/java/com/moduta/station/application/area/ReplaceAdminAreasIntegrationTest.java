package com.moduta.station.application.area;

import static com.moduta.station.domain.StationErrorCode.STN_INVALID_AREA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.station.application.area.dto.ReplaceAdminAreasCommand;
import com.moduta.station.domain.area.AdminArea;
import com.moduta.station.domain.area.AdminAreaRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** F-STN-11 사본 대조용 조회. D-STN-28 승인 원본을 검증하고 교체한다. */
@IntegrationTest
@SpringBootTest
class ReplaceAdminAreasIntegrationTest {
    private static final AdminArea OLD = new AdminArea("01000", "0100000001", "가람구", "가람동", true);
    private static final AdminArea NEXT = new AdminArea("02000", "0200000002", "나래구", "나래동", true);

    @Autowired
    ReplaceAdminAreas replace;

    @Autowired
    AdminAreaRepository areas;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transaction;

    @BeforeEach
    void setUp() {
        replace.execute(source("001", 1, OLD));
    }

    @Test
    @DisplayName("F-STN-11 기본 새 관할표에서 빠진 조합은 기존 대여소를 유지하며 비활성으로 보존한다")
    void preservesDisappearedPairWithoutChangingStationVersion() {
        jdbc.sql("""
                INSERT INTO station (station_id, station_name, address, latitude, longitude, district_code,
                                     admin_dong_code, rack_count)
                VALUES ('001-0193d4e7-1da0-7fa4-a501-f4c7b1632001','가람역','가람로 12',37.5665,126.978,
                        '01000','0100000001',12)
                """).update();
        replace.execute(source("001", 1, NEXT));
        assertThat(areas.list(null, 3))
                .containsExactly(new AdminArea("01000", "0100000001", "가람구", "가람동", false), NEXT);
        var renamed = new AdminArea("01000", "0100000001", "새구", "새2·3동", true);
        replace.execute(source("001", 2, NEXT, renamed));
        assertThat(areas.list(null, 3)).containsExactly(renamed, NEXT);
        assertThat(jdbc.sql("SELECT station_version FROM station")
                        .query(Long.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-STN-11 E1 관할 불일치·건수 누락·중복·명칭 충돌과 잘못된 코드는 기존 표를 보존한다")
    void rejectsInvalidReplacement() {
        for (var input : List.of(
                source("002", 1, NEXT),
                source("001", 0),
                source("001", 2, NEXT),
                source("001", 2, NEXT, NEXT),
                source("001", 2, NEXT, new AdminArea("02000", "0200000003", "다른구", "새동", true)),
                source("001", 2, NEXT, new AdminArea("03000", "0200000002", "다른구", "새동", true)),
                source("001", 1, new AdminArea("0100", "0100000002", "가람구", "다동", true)),
                source("001", 1, new AdminArea("01000", "010000000X", "가람구", "다동", true)),
                source("001", 1, new AdminArea("01000", "0100000002", " ", "다동", true)),
                source("001", 1, new AdminArea("01000", "0100000002", "Garam", "다동", true)),
                source("001", 1, new AdminArea("01000", "0100000002", "가람구", "123", true)),
                source("001", 1, new AdminArea("01000", "0100000002", "가람구", "가".repeat(101), true)))) {
            assertThatThrownBy(() -> replace.execute(input))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo(STN_INVALID_AREA));
            assertThat(areas.list(null, 3)).containsExactly(OLD);
        }
    }

    @Test
    @DisplayName("F-STN-11 E1 교체 커밋에 실패하면 추가와 비활성이 함께 취소된다")
    void rollsBackEntireReplacement() {
        transaction.executeWithoutResult(tx -> {
            replace.execute(source("001", 1, NEXT));
            assertThat(areas.list(null, 3)).hasSize(2);
            tx.setRollbackOnly();
        });
        assertThat(areas.list(null, 3)).containsExactly(OLD);
    }

    private static ReplaceAdminAreasCommand source(String tenant, int count, AdminArea... rows) {
        return ReplaceAdminAreasCommand.builder()
                .tenantId(tenant)
                .expectedCount(count)
                .rows(List.of(rows))
                .build();
    }
}
