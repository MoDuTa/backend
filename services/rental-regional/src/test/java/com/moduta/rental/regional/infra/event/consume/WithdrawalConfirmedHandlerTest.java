package com.moduta.rental.regional.infra.event.consume;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class WithdrawalConfirmedHandlerTest {

    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    private static final String OTHER_USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632041";
    private static final String CONFIRMED = """
            {"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040",
             "withdrawalRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632701","confirmedAt":"2026-12-19T18:00:04+09:00"}
            """;

    @Autowired
    WithdrawalConfirmedHandler handler;

    @Autowired
    CopyFixture fixture;

    @Test
    @DisplayName("F-RNT-27 탈퇴 확정 2단계 그 회원의 번호만 지우고 시도권을 모두 지우며, 대여와 요금 기록은 그대로 둔다")
    void unlinksUser() {
        addRecords("1", USER);
        addRecords("2", OTHER_USER);
        Map<String, Object> before = fixture.row("SELECT * FROM rental WHERE rental_id = '001-R1'");

        handler.handle(event(CONFIRMED));

        for (String table : linkedTables()) {
            assertThat(fixture.texts("SELECT coalesce(user_id, '없음') FROM %s ORDER BY 1".formatted(table)))
                    .as(table)
                    .containsExactlyInAnyOrder("없음", OTHER_USER);
        }
        assertThat(fixture.texts("SELECT user_id FROM rent_ticket")).containsOnly(OTHER_USER);
        Map<String, Object> after = fixture.row("SELECT * FROM rental WHERE rental_id = '001-R1'");
        assertThat(after)
                .containsEntry("status", before.get("status"))
                .containsEntry("fee_revision", before.get("fee_revision"))
                .containsEntry("end_reason", before.get("end_reason"));
        assertThat(fixture.row("SELECT * FROM withdrawal_done"))
                .containsEntry("user_id", USER)
                .doesNotContainEntry("cleaned_at", null);
    }

    @Test
    @DisplayName("EV-ACC-04 같은 탈퇴 확정이 다시 와도 한 번만 처리하고, 이 지역에 자료가 없는 회원도 기록한다")
    void processesOnce() {
        handler.handle(event(CONFIRMED));
        handler.handle(event(CONFIRMED));

        assertThat(fixture.count("withdrawal_done")).isOne();
    }

    @Test
    @DisplayName("ERD 3.35 회원 번호를 가진 업무 테이블을 빠짐없이 정리한다. 새 테이블이 생기면 정리 대상에 더해야 한다")
    void coversEveryLinkedTable() {
        assertThat(fixture.texts("""
                        SELECT table_name FROM information_schema.columns
                        WHERE table_schema = current_schema() AND column_name = 'user_id'
                          AND table_name NOT IN ('withdrawal_done', 'rent_ticket')
                        """)).containsExactlyInAnyOrderElementsOf(linkedTables());
    }

    @ParameterizedTest
    @ValueSource(strings = {"userId", "withdrawalRequestId", "confirmedAt"})
    @DisplayName("EV-ACC-04 필수값이 없으면 다시 시도하지 않고 실패 토픽으로 보낸다")
    void rejectsMissingField(String field) {
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> handler.handle(event(CONFIRMED.replace("\"" + field + "\"", "\"unknown\""))));
        assertThat(fixture.count("withdrawal_done")).isZero();
    }

    private static List<String> linkedTables() {
        return List.of("rent_request", "rental", "user_report", "signature_mismatch_report", "migrated_rental");
    }

    private static EventEnvelope event(String payload) {
        return EventEnvelopes.of("EV-ACC-04", null, payload);
    }

    private void addRecords(String suffix, String userId) {
        fixture.addRental("001-R" + suffix, "001-00000" + suffix, userId, "ENDED");
        for (String sql : List.of("""
                INSERT INTO user_report (report_id, report_type, target_type, target_id, user_id, reported_at)
                VALUES (:id, 'UNLOCK_FAIL', 'RENTAL', :id, :userId, :now)
                """, """
                INSERT INTO signature_mismatch_report
                    (bike_no, user_id, rent_request_id, candidate_results, recheck_result, is_counted, reported_at)
                VALUES ('001-000001', :userId, :id, '[]', 'MISMATCH', true, :now)
                """, """
                INSERT INTO migrated_rental
                    (history_id, legacy_org_id, legacy_rental_id, user_id, bike_no, rent_station_id, return_station_id,
                     started_at, ended_at, end_reason, content_hash)
                VALUES (:id, 'SEOUL_BIKE', :id, :userId, '001-000001', '001-S1', '001-S1', :now, :now, 'RETURNED', 'h')
                """, """
                INSERT INTO rent_ticket
                    (rent_request_id, user_id, bike_no, station_id, policy_version, pass_id, ride_minutes, status,
                     issued_at)
                VALUES (:id, :userId, '001-000001', '001-S1', 'P1', 'PASS', 60, 'USED', :now),
                       (:id || '-V', :userId, '001-000001', '001-S1', 'P1', 'PASS', 60, 'VALID', :now),
                       (:id || '-X', :userId, '001-000001', '001-S1', 'P1', 'PASS', 60, 'VOID', :now)
                """)) {
            fixture.jdbc()
                    .sql(sql)
                    .param("id", "001-R" + suffix)
                    .param("userId", userId)
                    .param("now", START)
                    .update();
        }
    }
}
