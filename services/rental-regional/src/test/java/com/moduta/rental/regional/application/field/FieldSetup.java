package com.moduta.rental.regional.application.field;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.KEY;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;

import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 현장 작업 시험의 자전거 상태. 자전거는 하루 전부터 그 상태였다. */
public final class FieldSetup {

    private FieldSetup() {}

    /** 자전거를 그 상태로 둔다. 대기면 대여소가 있어야 하므로 {@code stationId}를 넘긴다. */
    public static void place(JdbcClient jdbc, String bikeNo, String status, String stationId) {
        jdbc.sql("""
                UPDATE bike_usage
                SET usage_status = :status, current_station_id = :stationId, state_changed_at = :changedAt,
                    unrecovered_reason = CASE WHEN :status = 'UNRECOVERED' THEN 'THEFT' END,
                    rent_request_id = CASE WHEN :status = 'RENT_PENDING' THEN 'R1' END,
                    rental_id = CASE WHEN :status IN ('RIDING', 'TEMP_LOCKED') THEN 'R1' END
                WHERE bike_no = :bikeNo
                """)
                .param("bikeNo", bikeNo)
                .param("status", status)
                .param("stationId", stationId)
                .param("changedAt", START.minusDays(1))
                .update();
    }

    public static void place(JdbcClient jdbc, String status) {
        place(jdbc, BIKE, status, status.equals("IDLE") ? "001-S1" : null);
    }

    /** bike가 반영한 지정. 다음 지정이 이어서 번호를 받도록 마지막 순번도 넣는다. */
    public static void restrict(JdbcClient jdbc, String reasonType, long setSeq, long appliedSeq) {
        jdbc.sql("""
                INSERT INTO usage_restriction
                    (bike_no, reason_type, set_seq, applied_seq, occurred_at, requested_at, next_send_at)
                VALUES (:bikeNo, :reasonType, :setSeq, :appliedSeq, :at, :at, :at)
                """)
                .param("bikeNo", BIKE)
                .param("reasonType", reasonType)
                .param("setSeq", setSeq)
                .param("appliedSeq", appliedSeq)
                .param("at", START.minusHours(1))
                .update();
        jdbc.sql("INSERT INTO restriction_seq (bike_no, reason_type, last_seq) VALUES (?, ?, ?)")
                .param(BIKE)
                .param(reasonType)
                .param(setSeq)
                .update();
    }

    public static void setOperationStatus(JdbcClient jdbc, String status, boolean hasKey) {
        jdbc.sql("""
                UPDATE bike_copy SET operation_status = :status,
                    current_public_key = CASE WHEN :hasKey THEN decode(:key, 'base64') END
                WHERE bike_no = :bikeNo
                """)
                .param("bikeNo", BIKE)
                .param("status", status)
                .param("hasKey", hasKey)
                .param("key", KEY)
                .update();
    }

    public static Map<String, Object> usage(JdbcClient jdbc) {
        return jdbc.sql("SELECT * FROM bike_usage WHERE bike_no = ?")
                .param(BIKE)
                .query()
                .singleRow();
    }

    /** 등록 이력을 뺀 마지막 이용 상태 변경 이력 */
    public static Map<String, Object> lastHistory(JdbcClient jdbc) {
        return jdbc.sql(
                        "SELECT * FROM bike_usage_history WHERE cause_type <> 'REGISTERED' ORDER BY history_id DESC LIMIT 1")
                .query()
                .singleRow();
    }
}
