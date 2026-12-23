package com.moduta.station.application.station;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.station.api.admin.dto.ListAdminStationsResponse;
import com.moduta.station.api.admin.mapper.AdminStationReadApiMapper;
import com.moduta.station.domain.StationErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. 목록·상세의 지역 조회와 재고 예외를 확인한다. */
@IntegrationTest
@SpringBootTest
class AdminStationReadIntegrationTest {
    private static final String FIRST = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String SECOND = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
    private static final String THIRD = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003";

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ListAdminStations list;

    @Autowired
    GetAdminStation get;

    @Autowired
    AdminStationReadApiMapper api;

    @BeforeEach
    void setUp() {
        jdbc.sql("""
                INSERT INTO admin_area (district_code, admin_dong_code, district_name, admin_dong_name, is_active)
                VALUES ('11110', '1111051500', '종로구', '청운효자동', true)
                """).update();
    }

    @Test
    @DisplayName("F-STN-02 기본·A1 상태로 거른 뒤 번호순으로 다음 쪽을 읽고, 상세 조회는 이력과 버전을 바꾸지 않는다")
    void readsKeysetPageAndDetails() {
        station(THIRD, "OPERATING");
        station(FIRST, "OPERATING");
        station(SECOND, "PAUSED");
        jdbc.sql("""
                INSERT INTO station_inventory (station_id, available_count, stock_revision, stock_changed_at, applied_at)
                VALUES (:id, 13, 1, '2026-12-18 01:00:00Z', '2026-12-18 01:02:00Z')
                """).param("id", FIRST).update();

        var first = api.toResponse(list.execute(api.toCommand("OPERATING", null, 1)));
        assertThat(first.data())
                .extracting(ListAdminStationsResponse::getStationId)
                .containsExactly(FIRST);
        assertThat(first.page().nextCursor()).isNotBlank();
        assertThat(first.data().getFirst().getInventory().getAvailableCount()).isEqualTo(13);
        var second = api.toResponse(
                list.execute(api.toCommand("OPERATING", first.page().nextCursor(), 1)));
        assertThat(second.data())
                .extracting(ListAdminStationsResponse::getStationId)
                .containsExactly(THIRD);
        assertThat(second.page().nextCursor()).isNull();

        var detail = api.toResponse(get.execute(FIRST)).data();
        assertThat(detail.getInventory().getStatus()).isEqualTo("CURRENT");
        assertThat(detail.getInventory().getStockChangedAt().toString()).isEqualTo("2026-12-18T10:00+09:00");
        assertThat(detail.getRackCount()).isEqualTo(12);
        assertThat(detail.getAddress()).isEqualTo("가람로 12");
        assertThat(detail.getLatitude()).isEqualByComparingTo("37.5665");
        assertThat(detail.getAdminDongCode()).isEqualTo("1111051500");
        assertThat(detail.getOperatingHours()).isNull();
        assertThat(detail.getStationVersion()).isOne();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM station_change")
                        .query(Long.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event")
                        .query(Long.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-STN-02 A1 검색 조건이 없으면 기본 20개를 적용하고, 지점이 없으면 빈 목록을 반환한다")
    void emptyPage() {
        var page = api.toResponse(list.execute(api.toCommand(null, null, null)));
        assertThat(page.data()).isEmpty();
        assertThat(page.page().size()).isEqualTo(20);
        assertThat(page.page().nextCursor()).isNull();
    }

    @Test
    @DisplayName("F-STN-02 입력 다른 상태의 커서, 잘못된 커서, 상태, 범위를 벗어난 크기는 거절한다")
    void rejectsInvalidFilters() {
        station(FIRST, "OPERATING");
        station(SECOND, "OPERATING");
        String cursor = list.execute(api.toCommand("OPERATING", null, 1)).getNextCursor();
        assertThat(cursor).isNotBlank();
        invalid("CLOSED", cursor, 1);
        invalid(null, "?", 20);
        invalid(null, "", 20);
        invalid("ENDED", null, 20);
        invalid(null, null, 0);
        invalid(null, null, 101);
    }

    @Test
    @DisplayName("F-STN-02 E1 다른 지자체의 번호와 없는 번호 모두 같은 오류를 반환한다")
    void hidesUnknownStation() {
        station(FIRST, "OPERATING");
        missing("002" + FIRST.substring(3));
        missing(SECOND);
    }

    @Test
    @DisplayName("F-STN-02 E3 사본에 충돌·누락이 있는 지점은 지연, 사본 행이 없는 지점은 조회 실패로 표시한다")
    void delaysOnlyAffectedRows() {
        station(FIRST, "OPERATING");
        station(SECOND, "OPERATING");
        station(THIRD, "WAIT_INSTALL");
        jdbc.sql("""
                INSERT INTO station_inventory (station_id, available_count, stock_revision, stock_changed_at,
                                               applied_at, conflict_revision, required_revision)
                VALUES (:first, 2, 5, now(), now(), 5, NULL), (:second, 0, NULL, NULL, now(), NULL, 1)
                """).param("first", FIRST).param("second", SECOND).update();

        var items = list.execute(api.toCommand(null, null, null)).getItems();
        assertThat(items)
                .extracting(item -> item.getInventory().getStatus())
                .containsExactly("DELAYED", "DELAYED", "READ_FAILED");
        assertThat(items).allSatisfy(item -> {
            assertThat(item.getInventory().getAvailableCount()).isNull();
            assertThat(item.getInventory().getStockChangedAt()).isNull();
        });
        assertThat(items.getFirst().getInventory().getAppliedAt()).isNotNull();
        assertThat(items.getLast().getInventory().getAppliedAt()).isNull();
    }

    @Test
    @DisplayName("F-STN-02 E3 재고 SQL이 실패해도 같은 트랜잭션의 대여소 정보 변경은 유지한다")
    void rollsBackOnlyInventoryLookup() {
        station(FIRST, "OPERATING");
        transactions.executeWithoutResult(ignored -> {
            jdbc.sql("UPDATE station SET station_name = '새 지점' WHERE station_id = :id")
                    .param("id", FIRST)
                    .update();
            // 같은 연결에서 이 트랜잭션 동안만 재고 사본을 읽을 수 없게 한다.
            jdbc.sql("CREATE TEMP TABLE station_inventory (station_id text) ON COMMIT DROP")
                    .update();
            var detail = get.execute(FIRST);
            assertThat(detail.getStationName()).isEqualTo("새 지점");
            assertThat(detail.getInventory().getStatus()).isEqualTo("READ_FAILED");
        });
        assertThat(get.execute(FIRST).getStationName()).isEqualTo("새 지점");
    }

    @Test
    @DisplayName("F-STN-02 현장 운영 지도에서 마지막 쪽까지 설치 대기·폐쇄를 포함하고 상세와 같은 좌표를 얻는다")
    void readsMapCoordinatesAcrossPages() {
        station(FIRST, "WAIT_INSTALL");
        station(SECOND, "CLOSED");
        jdbc.sql("UPDATE station SET latitude=37.571234, longitude=126.981234 WHERE station_id=:id")
                .param("id", SECOND)
                .update();
        var first = api.toResponse(list.execute(api.toCommand(null, null, 1)));
        assertThat(first.page().nextCursor()).isNotBlank();
        var last = api.toResponse(list.execute(api.toCommand(null, first.page().nextCursor(), 1)));
        assertThat(last.page().nextCursor()).isNull();
        assertThat(first.data().getFirst().getStationId()).isEqualTo(FIRST);
        assertThat(last.data().getFirst().getStationId()).isEqualTo(SECOND);
        for (var station :
                java.util.List.of(first.data().getFirst(), last.data().getFirst())) {
            var detail = api.toResponse(get.execute(station.getStationId())).data();
            assertThat(station.getLatitude()).isEqualByComparingTo(detail.getLatitude());
            assertThat(station.getLongitude()).isEqualByComparingTo(detail.getLongitude());
            assertThat(station.getStatus()).isEqualTo(detail.getStatus());
        }
    }

    private void station(String id, String status) {
        jdbc.sql("""
                INSERT INTO station (station_id, station_name, address, latitude, longitude,
                                     district_code, admin_dong_code, rack_count, status)
                VALUES (:id, '가람역', '가람로 12', 37.5665, 126.978, '11110', '1111051500', 12, :status)
                """).param("id", id).param("status", status).update();
    }

    private void missing(String id) {
        assertThatThrownBy(() -> get.execute(id))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(StationErrorCode.STN_STATION_NOT_FOUND));
    }

    private void invalid(String status, String cursor, int size) {
        assertThatThrownBy(() -> list.execute(api.toCommand(status, cursor, size)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(StationErrorCode.STN_INVALID_INPUT));
    }
}
