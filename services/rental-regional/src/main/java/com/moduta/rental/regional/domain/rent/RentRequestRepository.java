package com.moduta.rental.regional.domain.rent;

import com.moduta.rental.regional.domain.device.DeviceKey;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여 요청(ERD 3.2). 대여 번호는 그 대여를 만든 대여 요청 번호와 같다. */
@Repository
@RequiredArgsConstructor
public class RentRequestRepository {

    private static final String SELECT = """
            SELECT rent_request_id, user_id, bike_no, encode(device_key, 'base64') AS device_key, station_id,
                   policy_version, pass_id, ride_minutes, status, slot_result, pass_mark_result, approved_at,
                   last_permit_at, attempt_deadline_at, escalated_at, fail_reason, decided_at, is_released_by_report,
                   slot_seq
            FROM rent_request
            """;

    private final JdbcClient jdbc;

    /**
     * 이 자전거로 했거나 이 단말이 승인한 대여 요청의 자전거. 둘 다 아니면 비어 있다.
     *
     * <p>단말을 다른 자전거로 옮긴 뒤 앞 자전거의 사건이 오면 두 자전거가 다르다(D-RNT-189).
     */
    public Optional<String> findBikeNo(String rentRequestId, String bikeNo, DeviceKey key) {
        return jdbc.sql("""
                SELECT bike_no FROM rent_request
                WHERE rent_request_id = :rentRequestId AND (bike_no = :bikeNo OR device_key = :key)
                """)
                .param("rentRequestId", rentRequestId)
                .param("bikeNo", bikeNo)
                .param("key", key.bytes())
                .query(String.class)
                .optional();
    }

    /** 단말의 열림 증거로 확정한 대여인지. 관리자가 확정한 대여는 아니다. */
    public boolean isConfirmedByOpenEvidence(String rentRequestId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM rent_request
                               WHERE rent_request_id = :rentRequestId AND status = 'CONFIRMED'
                                 AND decision_basis IN ('UNLOCK_EVIDENCE', 'LATE_EVIDENCE'))
                """)
                .param("rentRequestId", rentRequestId)
                .query(Boolean.class)
                .single();
    }

    /**
     * 시도권으로 해제 대기 대여 요청을 만든다. 시도 마감은 시도권의 발급 시각에서 정해진 값이고 뒤에 바꾸지 않는다.
     *
     * @param stationId 선점할 때 자전거가 놓여 있는 대여소. 사전 조회 뒤에 옮겼으면 시도권의 대여소와 다르다
     */
    public void insert(
            RentTicket ticket,
            DeviceKey key,
            String stationId,
            OffsetDateTime approvedAt,
            OffsetDateTime attemptDeadlineAt) {
        jdbc.sql("""
                INSERT INTO rent_request
                    (rent_request_id, user_id, bike_no, device_key, station_id, policy_version, pass_id, ride_minutes,
                     approved_at, attempt_deadline_at)
                VALUES (:id, :userId, :bikeNo, :deviceKey, :stationId, :policyVersion, :passId, :rideMinutes,
                        :approvedAt, :attemptDeadlineAt)
                """)
                .param("id", ticket.rentRequestId())
                .param("userId", ticket.userId())
                .param("bikeNo", ticket.bikeNo())
                .param("deviceKey", key.bytes())
                .param("stationId", stationId)
                .param("policyVersion", ticket.policyVersion())
                .param("passId", ticket.passId())
                .param("rideMinutes", ticket.rideMinutes())
                .param("approvedAt", approvedAt)
                .param("attemptDeadlineAt", attemptDeadlineAt)
                .update();
    }

    public Optional<RentRequest> find(String rentRequestId) {
        return jdbc.sql(SELECT + "WHERE rent_request_id = :id")
                .param("id", rentRequestId)
                .query((rs, row) -> toRequest(rs))
                .optional();
    }

    /** 잠그고 읽는다. 대여가 외래 키로 이 행을 가리키므로 {@code FOR UPDATE}로 잠그지 않는다. */
    public Optional<RentRequest> findForUpdate(String rentRequestId) {
        return jdbc.sql(SELECT + "WHERE rent_request_id = :id FOR NO KEY UPDATE")
                .param("id", rentRequestId)
                .query((rs, row) -> toRequest(rs))
                .optional();
    }

    /** 한 메시지가 다루는 대여 요청을 모두 잠근다. 자전거를 잠근 뒤 다른 대여 요청을 기다리지 않게 번호 순으로 먼저 잠근다. */
    public void lockAll(Collection<String> rentRequestIds) {
        jdbc.sql("""
                SELECT rent_request_id FROM rent_request WHERE rent_request_id = ANY(:ids)
                ORDER BY rent_request_id
                FOR NO KEY UPDATE
                """)
                .param("ids", rentRequestIds.toArray(String[]::new))
                .query(String.class)
                .list();
    }

    /** 그 자전거를 선점하고 있는 해제 대기 대여 요청 */
    public Optional<String> findPendingId(String bikeNo) {
        return jdbc.sql(
                        "SELECT rent_request_id FROM rent_request WHERE bike_no = :bikeNo AND status = 'PENDING_UNLOCK'")
                .param("bikeNo", bikeNo)
                .query(String.class)
                .optional();
    }

    /** 마지막 허가값이 {@code permitBefore}까지인데 결과가 정해지지 않았고 아직 이관하지 않은 대여 요청(F-RNT-19 1단계) */
    public List<String> findToEscalate(OffsetDateTime permitBefore) {
        return jdbc.sql("""
                SELECT rent_request_id FROM rent_request
                WHERE status = 'PENDING_UNLOCK' AND escalated_at IS NULL AND last_permit_at <= :permitBefore
                ORDER BY last_permit_at, rent_request_id
                """)
                .param("permitBefore", permitBefore)
                .query(String.class)
                .list();
    }

    /** 허가값을 한 번도 주지 않은 채 시도 마감이 {@code deadlineBefore}까지로 지난 대여 요청(F-RNT-19 4단계) */
    public List<String> findAbandoned(OffsetDateTime deadlineBefore) {
        return jdbc.sql("""
                SELECT rent_request_id FROM rent_request
                WHERE status = 'PENDING_UNLOCK' AND last_permit_at IS NULL AND attempt_deadline_at <= :deadlineBefore
                ORDER BY attempt_deadline_at, rent_request_id
                """)
                .param("deadlineBefore", deadlineBefore)
                .query(String.class)
                .list();
    }

    /**
     * 관리자에게 이관한 시각을 남긴다. 상태와 선점은 그대로 둔다.
     *
     * @return 0이면 그사이 결과가 정해졌거나 다른 pod가 먼저 이관했다
     */
    public int escalateIfPending(String rentRequestId, OffsetDateTime permitBefore, OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE rent_request SET escalated_at = :now
                WHERE rent_request_id = :id AND status = 'PENDING_UNLOCK' AND escalated_at IS NULL
                  AND last_permit_at <= :permitBefore
                """)
                .param("id", rentRequestId)
                .param("permitBefore", permitBefore)
                .param("now", now)
                .update();
    }

    /** 이 대여 요청이나 대여에 처리 전인 잠금 해제 실패 신고가 있는지 */
    public boolean hasOpenUnlockReport(String rentRequestId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM user_report
                               WHERE target_id = :id AND report_type = 'UNLOCK_FAIL' AND status = 'RECEIVED')
                """).param("id", rentRequestId).query(Boolean.class).single();
    }

    /** 해제 대기 중인 요청에 저장한 암호화된 세션 키 */
    public Optional<byte[]> findSessionKey(String rentRequestId) {
        return jdbc.sql("""
                SELECT session_key_enc FROM rent_request
                WHERE rent_request_id = :id AND session_key_enc IS NOT NULL
                """).param("id", rentRequestId).query(byte[].class).optional();
    }

    /** 자리를 잡았다고 남긴다. 0이면 그사이 결과가 정해졌다. */
    public int markSlotTakenIfPending(String rentRequestId) {
        return updateIfPending(rentRequestId, "slot_result = 'TAKEN'");
    }

    /** 이용권 사용을 표시했다고 남긴다. 0이면 그사이 결과가 정해졌다. */
    public int markPassMarkedIfPending(String rentRequestId) {
        return updateIfPending(rentRequestId, "pass_mark_result = 'MARKED'");
    }

    /**
     * 허가값 발급을 남긴다. 세션 키는 처음 발급할 때만 저장하고 뒤에는 같은 키를 쓴다(D-RNT-171).
     *
     * @return 0이면 그사이 결과가 정해져 허가값을 주면 안 된다
     */
    public int savePermitIfPending(String rentRequestId, OffsetDateTime issuedAt, byte[] encryptedSessionKey) {
        return jdbc.sql("""
                UPDATE rent_request
                SET last_permit_at = :issuedAt, session_key_enc = COALESCE(session_key_enc, :sessionKey)
                WHERE rent_request_id = :id AND status = 'PENDING_UNLOCK'
                """)
                .param("id", rentRequestId)
                .param("issuedAt", issuedAt)
                .param("sessionKey", encryptedSessionKey)
                .update();
    }

    /** 대여로 확정한다. 실패로 정한 요청이 늦은 열림 증거로 확정되면 실패 사유를 지우고 확정 시각을 바꾼다. */
    public void confirm(
            String rentRequestId, DecisionBasis basis, @Nullable AdminDecision admin, OffsetDateTime decidedAt) {
        decide(rentRequestId, RentRequestStatus.CONFIRMED, basis, null, admin, decidedAt);
    }

    public void fail(
            String rentRequestId,
            DecisionBasis basis,
            FailReason reason,
            @Nullable AdminDecision admin,
            OffsetDateTime decidedAt) {
        decide(rentRequestId, RentRequestStatus.FAILED, basis, reason, admin, decidedAt);
    }

    /** 중앙 rental이나 billing의 거절을 실패와 함께 남긴다. 받지 못한 결과는 비워 둔다. */
    public void saveRejected(String rentRequestId, FailReason reason) {
        String column = switch (reason) {
            case SLOT_REJECTED -> "slot_result";
            case PASS_REJECTED -> "pass_mark_result";
            default -> null;
        };
        if (column != null) {
            jdbc.sql("UPDATE rent_request SET " + column + " = 'REJECTED' WHERE rent_request_id = :id")
                    .param("id", rentRequestId)
                    .update();
        }
    }

    /**
     * 자리 차수를 하나 올린다. 자리 다시 잡기를 부르기 전과 대여 확정 전의 자리 해제마다 올린다(D-RNT-211).
     *
     * @return 올린 뒤의 차수
     */
    public int raiseSlotSeq(String rentRequestId) {
        return jdbc.sql("""
                UPDATE rent_request SET slot_seq = slot_seq + 1 WHERE rent_request_id = :id
                RETURNING slot_seq
                """).param("id", rentRequestId).query(Integer.class).single();
    }

    /** 신고로 이용자 자리를 비웠다고 남긴다. 이 요청으로는 허가값을 더 주지 않는다(R-RNT-02). */
    public void markReleasedByReport(String rentRequestId) {
        jdbc.sql("UPDATE rent_request SET is_released_by_report = true WHERE rent_request_id = :id")
                .param("id", rentRequestId)
                .update();
    }

    /**
     * 막힌 이용자의 재시도로 자리 해제를 다시 보낼 차례를 맡는다(D-RNT-134).
     *
     * @param before 이 시각보다 앞서 보냈거나 끝난 요청만 다시 보낸다
     * @return 0이면 다른 재시도가 먼저 맡았거나 아직 때가 아니다
     */
    public int markReleaseResentIfDue(String rentRequestId, OffsetDateTime now, OffsetDateTime before) {
        return jdbc.sql("""
                UPDATE rent_request SET release_resent_at = :now
                WHERE rent_request_id = :id AND (release_resent_at IS NULL OR release_resent_at <= :before)
                """)
                .param("id", rentRequestId)
                .param("now", now)
                .param("before", before)
                .update();
    }

    private int updateIfPending(String rentRequestId, String assignment) {
        return jdbc.sql("UPDATE rent_request SET " + assignment
                        + " WHERE rent_request_id = :id AND status = 'PENDING_UNLOCK'")
                .param("id", rentRequestId)
                .update();
    }

    private void decide(
            String rentRequestId,
            RentRequestStatus status,
            DecisionBasis basis,
            @Nullable FailReason reason,
            @Nullable AdminDecision admin,
            OffsetDateTime decidedAt) {
        jdbc.sql("""
                UPDATE rent_request
                SET status = :status, decision_basis = :basis, fail_reason = :reason, decided_at = :decidedAt,
                    decided_by = :decidedBy, decision_memo = :memo, session_key_enc = NULL
                WHERE rent_request_id = :id
                """)
                .param("id", rentRequestId)
                .param("status", status.name())
                .param("basis", basis.name())
                .param("reason", reason == null ? null : reason.name())
                .param("decidedAt", decidedAt)
                .param("decidedBy", admin == null ? null : admin.decidedBy())
                .param("memo", admin == null ? null : admin.memo())
                .update();
    }

    private static RentRequest toRequest(ResultSet rs) throws SQLException {
        String failReason = rs.getString("fail_reason");
        return new RentRequest(
                rs.getString("rent_request_id"),
                rs.getString("user_id"),
                rs.getString("bike_no"),
                DeviceKey.of(rs.getString("device_key")),
                rs.getString("station_id"),
                rs.getString("policy_version"),
                rs.getString("pass_id"),
                rs.getInt("ride_minutes"),
                RentRequestStatus.valueOf(rs.getString("status")),
                is(rs.getString("slot_result"), "TAKEN"),
                is(rs.getString("pass_mark_result"), "MARKED"),
                rs.getObject("approved_at", OffsetDateTime.class),
                rs.getObject("last_permit_at", OffsetDateTime.class),
                rs.getObject("attempt_deadline_at", OffsetDateTime.class),
                rs.getObject("escalated_at", OffsetDateTime.class),
                failReason == null ? null : FailReason.valueOf(failReason),
                rs.getObject("decided_at", OffsetDateTime.class),
                rs.getBoolean("is_released_by_report"),
                rs.getInt("slot_seq"));
    }

    private static @Nullable Boolean is(@Nullable String value, String expected) {
        return value == null ? null : value.equals(expected);
    }
}
