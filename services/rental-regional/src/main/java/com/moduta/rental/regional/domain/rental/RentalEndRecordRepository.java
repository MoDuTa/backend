package com.moduta.rental.regional.domain.rental;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여가 처음 끝났을 때의 값(ERD 3.6). 뒤에 정정해도 처음 값은 바꾸지 않는다. 날짜는 한국 시각이다. */
@Repository
@RequiredArgsConstructor
public class RentalEndRecordRepository {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final JdbcClient jdbc;

    /**
     * 첫 종료를 남긴다.
     *
     * <p>첫 요금({@link RentalFeeRepository#insert})과 한 트랜잭션에서 넣어야 한다. 종료하면서 확정한 요금인지를 두 행의 생성 시각으로 가린다
     * ({@link RentalRepository#findEnd}).
     */
    public void insert(Rental rental, RideEnd end, OffsetDateTime now) {
        jdbc.sql("""
                INSERT INTO rental_end_record
                    (rental_id, started_on, first_recorded_on, first_ended_at, first_end_reason,
                     first_return_station_id, is_first_late_return, is_first_no_charge)
                VALUES (:rentalId, :startedOn, :recordedOn, :endedAt, :endReason, :stationId, :isLate, :isNoCharge)
                """)
                .param("rentalId", rental.rentalId())
                .param("startedOn", toKoreanDate(rental.startedAt()))
                .param("recordedOn", toKoreanDate(now))
                .param("endedAt", end.endedAt())
                .param("endReason", end.reason().name())
                .param("stationId", end.returnStationId())
                .param("isLate", end.isLateReturn())
                .param("isNoCharge", end.isNoCharge())
                .update();
    }

    /** 대여 종료를 정정해 다시 보낸 날을 남긴다. 0이면 이미 다시 보냈다(D-RNT-102). */
    public int markResentIfFirst(String rentalId, OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE rental_end_record SET resent_on = :resentOn WHERE rental_id = :rentalId AND resent_on IS NULL
                """)
                .param("rentalId", rentalId)
                .param("resentOn", toKoreanDate(now))
                .update();
    }

    /** 이미 끝난 대여를 요금 없이 종료로 바꾼 날을 남긴다. 통계가 이날 대여 건수에서 뺀다(F-RNT-32). 0이면 이미 남겼다. */
    public int markUnusedFixedIfFirst(String rentalId, OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE rental_end_record SET unused_fixed_on = :fixedOn
                WHERE rental_id = :rentalId AND unused_fixed_on IS NULL AND NOT is_first_no_charge
                """)
                .param("rentalId", rentalId)
                .param("fixedOn", toKoreanDate(now))
                .update();
    }

    private static LocalDate toKoreanDate(OffsetDateTime time) {
        return time.atZoneSameInstant(KOREA).toLocalDate();
    }
}
