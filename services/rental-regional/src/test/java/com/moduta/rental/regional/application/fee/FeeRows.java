package com.moduta.rental.regional.application.fee;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;

import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 요금 시험이 함께 쓰는 끝난 대여와 확정 차수. 다시 보낼 시각은 확정 10분 뒤다. */
public record FeeRows(CopyFixture fixture) {

    public static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";

    /** 09:00에 첫 차수를 확정한 대여 */
    public void addRental(String rentalId, int amount) {
        addRental(rentalId, USER, amount, START);
    }

    public void addRental(String rentalId, @Nullable String userId, int amount, OffsetDateTime confirmedAt) {
        fixture.addRental(rentalId, BIKE, userId, "ENDED");
        addRevision(rentalId, 1, amount, confirmedAt);
    }

    public void addRevision(String rentalId, int revision, int amount, OffsetDateTime confirmedAt) {
        fixture.jdbc()
                .sql("""
                        INSERT INTO rental_fee (rental_id, revision, amount, end_reason, ended_at, correction_cause,
                                                confirmed_at, next_send_at)
                        VALUES (:rentalId, :revision, :amount, 'RETURNED', :start,
                                CASE WHEN :revision > 1 THEN 'EVIDENCE_RETURN' END, :confirmedAt,
                                CAST(:confirmedAt AS timestamptz) + interval '10 minutes')
                        """)
                .param("rentalId", rentalId)
                .param("revision", revision)
                .param("amount", amount)
                .param("start", START)
                .param("confirmedAt", confirmedAt)
                .update();
    }

    /** 요금이 같은 대여를 한꺼번에 넣는다. 번호는 {@code prefix} 뒤에 1부터 붙인다. */
    public void addMany(String prefix, int count, int amount, OffsetDateTime confirmedAt) {
        for (String sql : List.of("""
                INSERT INTO rent_request (rent_request_id, user_id, bike_no, device_key, station_id, policy_version,
                                          pass_id, ride_minutes, status, approved_at, decision_basis, decided_at)
                SELECT :prefix || n, :userId, '001-000001', decode(repeat('00', 32), 'hex'), '001-S1', 'P1', 'PASS',
                       60, 'CONFIRMED', :start, 'DEVICE_EVENT', :start
                FROM generate_series(1, :count) n
                """, """
                INSERT INTO rental (rental_id, user_id, bike_no, status, started_at, due_at, pass_id, rent_station_id,
                                    ended_at, end_reason, is_late_return)
                SELECT :prefix || n, :userId, '001-000001', 'ENDED', :start, CAST(:start AS timestamptz) + interval '1 hour',
                       'PASS', '001-S1', :start,
                       'RETURNED', false
                FROM generate_series(1, :count) n
                """, """
                INSERT INTO rental_fee (rental_id, revision, amount, end_reason, ended_at, confirmed_at, next_send_at)
                SELECT :prefix || n, 1, :amount, 'RETURNED', :start, :confirmedAt,
                       CAST(:confirmedAt AS timestamptz) + interval '10 minutes'
                FROM generate_series(1, :count) n
                """)) {
            fixture.jdbc()
                    .sql(sql)
                    .param("prefix", prefix)
                    .param("count", count)
                    .param("userId", USER)
                    .param("amount", amount)
                    .param("start", START)
                    .param("confirmedAt", confirmedAt)
                    .update();
        }
    }

    /** '차수 결과' 목록. 결과가 없으면 '대기'다. */
    public List<String> results(String rentalId) {
        return fixture.texts("""
                SELECT revision || ' ' || coalesce(billing_result, '대기') FROM rental_fee
                WHERE rental_id = '%s' ORDER BY revision
                """.formatted(rentalId));
    }

    /** '종류 관련번호 상태' 목록 */
    public List<String> anomalies() {
        return fixture.texts("""
                SELECT anomaly_type || ' ' || related_id || ' ' || status FROM anomaly ORDER BY occurred_at, dedupe_key
                """);
    }
}
