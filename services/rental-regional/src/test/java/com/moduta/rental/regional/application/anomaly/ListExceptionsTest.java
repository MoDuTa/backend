package com.moduta.rental.regional.application.anomaly;

import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.ADMIN;
import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.time;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.anomaly.dto.ListExceptionsCommand;
import com.moduta.rental.regional.application.anomaly.dto.ListExceptionsCommand.ListExceptionsCommandBuilder;
import com.moduta.rental.regional.application.anomaly.dto.ListExceptionsResult;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.anomaly.ExceptionItem;
import com.moduta.rental.regional.domain.anomaly.ExceptionKind;
import com.moduta.rental.regional.domain.anomaly.ExceptionStatus;
import com.moduta.rental.regional.domain.anomaly.NextAction;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@CopyTest
class ListExceptionsTest {

    @Autowired
    ListExceptions listExceptions;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MovableClock clock;

    ExceptionFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new ExceptionFixture(jdbc);
    }

    @Test
    @DisplayName("F-RNT-15 기본: 처리 전인 이관 요청과 이상 건을 생긴 순서로 섞어 준다")
    void listsOpen() {
        fixture.addAnomaly("A2", AnomalyType.GPS_TOO_FAR, "001-R1", "2026-12-19T15:00:00");
        fixture.addRequest("001-Q1", "PENDING_UNLOCK", "2026-12-19T14:10:00", null);
        fixture.addAnomaly("A1", AnomalyType.NO_FEE_ITEMS, "001-R2", "2026-12-19T14:00:00");
        // 이관하지 않은 요청과 처리한 건은 넣지 않는다
        fixture.addRequest("001-Q2", "PENDING_UNLOCK", null, null);
        fixture.addRequest("001-Q3", "FAILED", "2026-12-19T14:10:00", ADMIN);

        List<ExceptionItem> items = list(command()).items();

        assertThat(items).extracting(ExceptionItem::getExceptionId).containsExactly("A1", "001-Q1", "A2");
        ExceptionItem request = items.get(1);
        assertThat(request.getKind()).isEqualTo(ExceptionKind.ESCALATED_REQUEST);
        assertThat(request.getAnomalyType()).isNull();
        assertThat(request.getBikeNo()).isEqualTo(BIKE);
        assertThat(request.getStationId()).isEqualTo("001-S1");
        assertThat(request.getRelatedId()).isNull();
        assertThat(request.getEvidence()).isNull();
        assertThat(request.getStatus()).isEqualTo(ExceptionStatus.OPEN);
        assertThat(request.getOccurredAt()).isAtSameInstantAs(time("2026-12-19T14:10:00"));
        assertThat(request.getClosedBy()).isNull();
        assertThat(request.getClosedAt()).isNull();
        assertThat(request.getNextAction()).isEqualTo(NextAction.DECIDE_REQUEST);
        ExceptionItem anomaly = items.getLast();
        assertThat(anomaly.getKind()).isEqualTo(ExceptionKind.ANOMALY);
        assertThat(anomaly.getAnomalyType()).isEqualTo(AnomalyType.GPS_TOO_FAR);
        assertThat(anomaly.getRelatedId()).isEqualTo("001-R1");
        assertThat(anomaly.getEvidence()).isEqualTo(Map.of("distanceM", 83.5));
        assertThat(anomaly.getNextAction()).isEqualTo(NextAction.CLOSE);
    }

    @Test
    @DisplayName("F-RNT-15, D-RNT-224 처리된 건을 고르면 결과가 정해진 이관 요청과 닫힌 이상 건을 처리자와 함께 준다")
    void listsClosed() {
        fixture.addRequest("001-Q1", "FAILED", "2026-12-19T14:10:00", ADMIN);
        fixture.addRequest("001-Q2", "CONFIRMED", "2026-12-19T14:20:00", null);
        fixture.addRequest("001-Q3", "PENDING_UNLOCK", "2026-12-19T14:30:00", null);
        fixture.addAnomaly("A1", AnomalyType.NO_FEE_ITEMS, "001-R1", "2026-12-19T14:40:00");
        jdbc.sql("UPDATE anomaly SET status = 'CLOSED', closed_by = ?, closed_at = ?")
                .params(ADMIN, time("2026-12-19T17:00:00"))
                .update();
        fixture.addAnomaly("A2", AnomalyType.GPS_TOO_FAR, null, "2026-12-19T14:50:00");

        List<ExceptionItem> items =
                list(command().status(ExceptionStatus.CLOSED)).items();

        assertThat(items).extracting(ExceptionItem::getExceptionId).containsExactly("001-Q1", "001-Q2", "A1");
        assertThat(items).extracting(ExceptionItem::getClosedBy).containsExactly(ADMIN, "SYSTEM", ADMIN);
        assertThat(items.getFirst().getClosedAt()).isAtSameInstantAs(time("2026-12-19T16:00:00"));
        assertThat(items.getLast().getClosedAt()).isAtSameInstantAs(time("2026-12-19T17:00:00"));
        assertThat(items.getLast().getNextAction()).isEqualTo(NextAction.CONFIRM_FEE);
    }

    @ParameterizedTest
    @CsvSource({
        "ESCALATED_REQUEST,,001-Q1",
        "ANOMALY,,A1;A2",
        "ANOMALY,GPS_TOO_FAR,A2",
        ",GPS_TOO_FAR,A2",
        "ESCALATED_REQUEST,GPS_TOO_FAR,",
        ",LTE_SHADOW,"
    })
    @DisplayName("API-RNT-18 구분과 이상 건 종류로 거른다. 종류로 거르면 이관 요청은 넣지 않는다")
    void filters(@Nullable ExceptionKind kind, @Nullable AnomalyType type, @Nullable String ids) {
        fixture.addRequest("001-Q1", "PENDING_UNLOCK", "2026-12-19T14:00:00", null);
        fixture.addAnomaly("A1", AnomalyType.NO_FEE_ITEMS, "001-R1", "2026-12-19T14:10:00");
        fixture.addAnomaly("A2", AnomalyType.GPS_TOO_FAR, null, "2026-12-19T14:20:00");

        assertThat(list(command().kind(kind).anomalyType(type)).items())
                .extracting(ExceptionItem::getExceptionId)
                .containsExactlyElementsOf(ids == null ? List.of() : List.of(ids.split(";")));
    }

    @Test
    @DisplayName("API-RNT-18 생긴 날짜는 한국 날짜로 거르고 보내지 않은 쪽은 제한하지 않는다")
    void filtersByKoreanDate() {
        fixture.addAnomaly("A1", AnomalyType.GPS_TOO_FAR, null, "2026-12-18T23:59:59");
        fixture.addAnomaly("A2", AnomalyType.GPS_TOO_FAR, null, "2026-12-19T00:00:00");
        fixture.addRequest("001-Q1", "PENDING_UNLOCK", "2026-12-19T23:59:59", null);
        fixture.addRequest("001-Q2", "PENDING_UNLOCK", "2026-12-20T00:00:00", null);
        LocalDate day = LocalDate.parse("2026-12-19");

        assertThat(ids(command().from(day).to(day))).containsExactly("A2", "001-Q1");
        assertThat(ids(command().from(day))).containsExactly("A2", "001-Q1", "001-Q2");
        assertThat(ids(command().to(day))).containsExactly("A1", "A2", "001-Q1");
        assertRejected(command().from(day).to(day.minusDays(1)), RentalErrorCode.RNT_INVALID_REQUEST);
    }

    @Test
    @DisplayName("API-RNT-18 같은 시각에 생긴 건이 섞여 있어도 이어 받으면 빠지거나 겹치지 않는다")
    void pages() {
        for (int i = 1; i <= 3; i++) {
            fixture.addAnomaly("A" + i, AnomalyType.GPS_TOO_FAR, null, "2026-12-19T14:00:00");
            fixture.addRequest("001-Q" + i, "PENDING_UNLOCK", "2026-12-19T14:00:00", null);
        }
        List<String> all = ids(command());

        List<String> read = new ArrayList<>();
        String cursor = null;
        do {
            ListExceptionsResult page = list(command().size(2).cursor(cursor));
            assertThat(page.items()).hasSize(2);
            page.items().forEach(item -> read.add(item.getExceptionId()));
            cursor = page.nextCursor();
        } while (cursor != null);

        assertThat(read).hasSize(6).isEqualTo(all);
    }

    @Test
    @DisplayName("API-RNT-18 조건을 바꿔 이어 받으면 400으로 거절한다")
    void rejectsCursorOfOtherConditions() {
        fixture.addAnomaly("A1", AnomalyType.GPS_TOO_FAR, null, "2026-12-19T14:00:00");
        fixture.addAnomaly("A2", AnomalyType.GPS_TOO_FAR, null, "2026-12-19T14:10:00");
        String cursor = list(command().size(1)).nextCursor();

        assertThat(cursor).isNotNull();
        assertRejected(command().kind(ExceptionKind.ANOMALY).cursor(cursor), RentalErrorCode.RNT_INVALID_REQUEST);
    }

    @ParameterizedTest
    @EnumSource(AnomalyType.class)
    @DisplayName("API-RNT-18 이상 건 23가지를 모두 읽고 다음 처리를 종류로 정한다")
    void readsEveryType(AnomalyType type) {
        fixture.addAnomaly("A1", type, null, "2026-12-19T14:00:00");

        assertThat(list(command()).items())
                .singleElement()
                .satisfies(item -> assertThat(item.getNextAction())
                        .isEqualTo(
                                switch (type) {
                                    case NO_FEE_ITEMS -> NextAction.CONFIRM_FEE;
                                    case BEACON_SUSPECT -> NextAction.STATION_INSPECTION;
                                    case FOUND_OTHER_TENANT -> NextAction.MANUAL_RECOVERY;
                                    default -> NextAction.CLOSE;
                                }));
    }

    @Test
    @DisplayName("R-RNT-13 운영 종료 전에는 지자체 관리자만, 종료한 뒤에는 중앙 MASTER만 본다")
    void checksTenantEnded() {
        assertRejected(command().isCentralMaster(true), RentalErrorCode.RNT_ACCESS_DENIED);
        fixture.endTenant();

        assertRejected(command(), RentalErrorCode.RNT_ACCESS_DENIED);
        assertThat(list(command().isCentralMaster(true)).items()).isEmpty();
    }

    @Test
    @DisplayName("R-RNT-13, D-RNT-55 종료 확정을 받기 전이라도 예정 시각이 지났으면 종료한 것으로 보고 중앙 MASTER만 본다")
    void checksScheduledEnd() {
        fixture.scheduleEnd("2026-12-24T10:00:00");

        assertThat(list(command()).items()).isEmpty();
        assertRejected(command().isCentralMaster(true), RentalErrorCode.RNT_ACCESS_DENIED);
        clock.moveTo(time("2026-12-24T10:00:00").toZonedDateTime());

        assertRejected(command(), RentalErrorCode.RNT_ACCESS_DENIED);
        assertThat(list(command().isCentralMaster(true)).items()).isEmpty();
    }

    private List<String> ids(ListExceptionsCommandBuilder command) {
        return list(command).items().stream().map(ExceptionItem::getExceptionId).toList();
    }

    private ListExceptionsResult list(ListExceptionsCommandBuilder command) {
        return listExceptions.execute(command.build());
    }

    private void assertRejected(ListExceptionsCommandBuilder command, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> list(command))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private static ListExceptionsCommandBuilder command() {
        return ListExceptionsCommand.builder().status(ExceptionStatus.OPEN).size(20);
    }
}
