package com.moduta.rental.regional.domain.templock;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 임시잠금 해제 요청(ERD 3.8). 요청을 바꾸기 전에 그 대여를 먼저 잠근다. */
@Repository
@RequiredArgsConstructor
public class TempUnlockRequestRepository {

    private final JdbcClient jdbc;

    /** 그 대여의 임시잠금 해제 요청인지 */
    public boolean existsForRental(String unlockRequestId, String rentalId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM temp_unlock_request
                               WHERE unlock_request_id = :unlockRequestId AND rental_id = :rentalId)
                """)
                .param("unlockRequestId", unlockRequestId)
                .param("rentalId", rentalId)
                .query(Boolean.class)
                .single();
    }

    /** 임시잠금 해제 요청들의 대여. 대여 요청 번호처럼 여기에 없는 번호는 건너뛴다. */
    public List<String> findRentalIds(Collection<String> requestIds) {
        return jdbc.sql("SELECT DISTINCT rental_id FROM temp_unlock_request WHERE unlock_request_id = ANY(:ids)")
                .param("ids", requestIds.toArray(String[]::new))
                .query(String.class)
                .list();
    }

    /** 그 자전거로 한 대여의 해제 대기 요청. 대여가 끝난 뒤에도 결과를 모르면 남아 있다. */
    public List<String> findPendingIds(String bikeNo) {
        return jdbc.sql("""
                SELECT t.unlock_request_id
                FROM temp_unlock_request t JOIN rental r ON r.rental_id = t.rental_id
                WHERE r.bike_no = :bikeNo AND t.status = 'PENDING_UNLOCK'
                ORDER BY t.unlock_request_id
                """).param("bikeNo", bikeNo).query(String.class).list();
    }

    /** 본인 대여의 요청. 없으면 비어 있다. */
    public Optional<TempUnlockRequest> findMine(String unlockRequestId, String userId) {
        return jdbc.sql("""
                SELECT t.* FROM temp_unlock_request t JOIN rental r ON r.rental_id = t.rental_id
                WHERE t.unlock_request_id = :id AND r.user_id = :userId
                """)
                .param("id", unlockRequestId)
                .param("userId", userId)
                .query((rs, row) -> toRequest(rs))
                .optional();
    }

    public TempUnlockRequest get(String unlockRequestId) {
        return jdbc.sql("SELECT * FROM temp_unlock_request WHERE unlock_request_id = :id")
                .param("id", unlockRequestId)
                .query((rs, row) -> toRequest(rs))
                .single();
    }

    /** 암호화한 새 세션 키. 해제 대기에만 있다. */
    public Optional<byte[]> findSessionKey(String unlockRequestId) {
        return jdbc.sql("""
                SELECT session_key_enc FROM temp_unlock_request
                WHERE unlock_request_id = :id AND session_key_enc IS NOT NULL
                """).param("id", unlockRequestId).query(byte[].class).optional();
    }

    /** 잠근 대여의 새 시도권을 만든다. 같은 대여의 끝나지 않은 앞 요청은 무효로 바꾼다. */
    public void replaceOpen(
            String unlockRequestId,
            String rentalId,
            TempUnlockReason reason,
            OffsetDateTime issuedAt,
            OffsetDateTime attemptDeadlineAt) {
        jdbc.sql("""
                UPDATE temp_unlock_request SET status = 'VOID', decided_at = :now, session_key_enc = NULL
                WHERE rental_id = :rentalId AND status IN ('ISSUED', 'PENDING_UNLOCK')
                """).param("rentalId", rentalId).param("now", issuedAt).update();
        jdbc.sql("""
                INSERT INTO temp_unlock_request
                    (unlock_request_id, rental_id, reason, status, issued_at, attempt_deadline_at)
                VALUES (:id, :rentalId, :reason, 'ISSUED', :issuedAt, :deadlineAt)
                """)
                .param("id", unlockRequestId)
                .param("rentalId", rentalId)
                .param("reason", reason.name())
                .param("issuedAt", issuedAt)
                .param("deadlineAt", attemptDeadlineAt)
                .update();
    }

    /** 첫 허가값을 주면서 해제 대기로 바꾸고 세션 키를 남긴다. 0이면 시도권만 발급한 요청이 아니다. */
    public int startPending(String unlockRequestId, byte[] sessionKeyEnc) {
        return jdbc.sql("""
                UPDATE temp_unlock_request SET status = 'PENDING_UNLOCK', session_key_enc = :sessionKey
                WHERE unlock_request_id = :id AND status = 'ISSUED'
                """)
                .param("id", unlockRequestId)
                .param("sessionKey", sessionKeyEnc)
                .update();
    }

    /** 열림이 확인된 요청을 해제됨으로 바꾼다. 무효나 실패로 정한 뒤에 늦게 온 열림도 사실대로 남긴다. */
    public void markUnlocked(String unlockRequestId, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE temp_unlock_request SET status = 'UNLOCKED', decided_at = :now, session_key_enc = NULL
                WHERE unlock_request_id = :id AND status <> 'UNLOCKED'
                """).param("id", unlockRequestId).param("now", now).update();
    }

    /** 허가값이 실행되지 않은 요청을 실패로 바꾼다. 대여와 자전거의 이용 상태는 그대로다. */
    public void failIfPending(String unlockRequestId, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE temp_unlock_request SET status = 'FAILED', decided_at = :now, session_key_enc = NULL
                WHERE unlock_request_id = :id AND status = 'PENDING_UNLOCK'
                """).param("id", unlockRequestId).param("now", now).update();
    }

    private static TempUnlockRequest toRequest(ResultSet rs) throws SQLException {
        return new TempUnlockRequest(
                rs.getString("unlock_request_id"),
                rs.getString("rental_id"),
                TempUnlockStatus.valueOf(rs.getString("status")),
                rs.getObject("attempt_deadline_at", OffsetDateTime.class));
    }
}
