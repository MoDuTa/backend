package com.moduta.simulator.domain.device;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 단말 난수와 해제 실행 기록(ERD 3.4). */
@Repository
@RequiredArgsConstructor
public class UnlockAttemptRepository {

    private final JdbcClient jdbc;

    /**
     * 새 난수를 낸다. 같은 요청 번호로 낸 이전 난수와 임시 키는 버린다.
     *
     * @return 이미 해제를 실행한 요청이면 0이고 행을 바꾸지 않는다(D-SIM-31)
     */
    public int issueNonceIfNotExecuted(
            VirtualDevice device,
            String requestId,
            PermitPurpose purpose,
            int issueNo,
            byte[] nonce,
            byte[] ephemeralPrivateKeyEnc,
            OffsetDateTime issuedAt,
            OffsetDateTime expiresAt) {
        return jdbc.sql("""
                INSERT INTO unlock_attempt
                    (device_id, request_id, purpose, issue_no, nonce, ephemeral_private_key_enc, nonce_issued_at,
                     nonce_expires_at, boot_no, status)
                VALUES (:deviceId, :requestId, :purpose, :issueNo, :nonce, :ephemeralKey, :issuedAt, :expiresAt, :bootNo,
                        'ISSUED')
                ON CONFLICT (device_id, request_id) DO UPDATE
                SET purpose = EXCLUDED.purpose, issue_no = EXCLUDED.issue_no, nonce = EXCLUDED.nonce,
                    ephemeral_private_key_enc = EXCLUDED.ephemeral_private_key_enc,
                    nonce_issued_at = EXCLUDED.nonce_issued_at, nonce_expires_at = EXCLUDED.nonce_expires_at,
                    boot_no = EXCLUDED.boot_no, status = 'ISSUED'
                WHERE unlock_attempt.status <> 'EXECUTED'
                """)
                .param("deviceId", device.getDeviceId())
                .param("requestId", requestId)
                .param("purpose", purpose.name())
                .param("issueNo", issueNo)
                .param("nonce", nonce)
                .param("ephemeralKey", ephemeralPrivateKeyEnc)
                .param("issuedAt", issuedAt)
                .param("expiresAt", expiresAt)
                .param("bootNo", device.getBootNo())
                .update();
    }

    public @Nullable UnlockAttempt find(String deviceId, String requestId) {
        return jdbc.sql("""
                SELECT purpose, nonce, ephemeral_private_key_enc, nonce_expires_at, boot_no, rental_id, executed_at,
                       exec_event_seq, result, result_event_seq
                FROM unlock_attempt WHERE device_id = :deviceId AND request_id = :requestId
                """)
                .param("deviceId", deviceId)
                .param("requestId", requestId)
                .query((rs, row) -> {
                    String result = rs.getString("result");
                    return UnlockAttempt.builder()
                            .purpose(PermitPurpose.valueOf(rs.getString("purpose")))
                            .nonce(rs.getBytes("nonce"))
                            .ephemeralPrivateKeyEnc(rs.getBytes("ephemeral_private_key_enc"))
                            .nonceExpiresAt(rs.getObject("nonce_expires_at", OffsetDateTime.class))
                            .bootNo(rs.getLong("boot_no"))
                            .rentalId(rs.getString("rental_id"))
                            .executedAt(rs.getObject("executed_at", OffsetDateTime.class))
                            .execEventSeq(rs.getObject("exec_event_seq", Long.class))
                            .result(result == null ? null : UnlockResult.valueOf(result))
                            .resultEventSeq(rs.getObject("result_event_seq", Long.class))
                            .build();
                })
                .optional()
                .orElse(null);
    }

    /**
     * 상태 보고에 싣는 최근 요청의 해제 기록. 오래된 것부터다.
     *
     * <p>rental이 아직 확인하지 않은 해제는 오래됐어도 싣는다. 빠지면 rental이 실행하지 않은 것으로 볼 수 있다(Rent R-RNT-05).
     */
    public List<UnlockRecord> findRecent(String deviceId, OffsetDateTime issuedFrom) {
        return jdbc.sql("""
                SELECT u.request_id, u.status = 'EXECUTED' AS is_executed, u.result FROM unlock_attempt u
                WHERE u.device_id = :deviceId
                  AND (u.nonce_issued_at >= :issuedFrom
                       OR EXISTS (
                           SELECT 1 FROM pending_event p
                           WHERE p.device_id = u.device_id AND p.event_seq IN (u.exec_event_seq, u.result_event_seq)))
                ORDER BY u.nonce_issued_at, u.request_id
                """)
                .param("deviceId", deviceId)
                .param("issuedFrom", issuedFrom)
                .query((rs, row) -> {
                    String result = rs.getString("result");
                    return new UnlockRecord(
                            rs.getString("request_id"),
                            rs.getBoolean("is_executed"),
                            result == null ? null : UnlockResult.valueOf(result));
                })
                .list();
    }

    /**
     * 난수를 써서 해제 실행과 결과를 남긴다. 난수와 임시 키는 함께 버린다.
     *
     * @return 난수를 이미 썼거나 기한이 지났으면 0. 이때 잠금을 열지 않는다
     */
    public int executeIfIssued(
            String deviceId,
            String requestId,
            byte[] nonce,
            String rentalId,
            long execEventSeq,
            UnlockResult result,
            long resultEventSeq,
            OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE unlock_attempt
                SET status = 'EXECUTED', nonce = NULL, ephemeral_private_key_enc = NULL, rental_id = :rentalId,
                    executed_at = :now, exec_event_seq = :execEventSeq, result = :result, result_event_seq = :resultEventSeq
                WHERE device_id = :deviceId AND request_id = :requestId AND status = 'ISSUED' AND nonce = :nonce
                  AND nonce_expires_at > :now
                """)
                .param("deviceId", deviceId)
                .param("requestId", requestId)
                .param("nonce", nonce)
                .param("rentalId", rentalId)
                .param("execEventSeq", execEventSeq)
                .param("result", result.name())
                .param("resultEventSeq", resultEventSeq)
                .param("now", now)
                .update();
    }

    /** 쓰지 않은 난수와 임시 키를 버린다. 해제를 실행한 기록은 그대로 둔다(D-SIM-31). */
    public void discardIssued(String deviceId) {
        jdbc.sql("""
                UPDATE unlock_attempt
                SET status = 'DISCARDED', nonce = NULL, ephemeral_private_key_enc = NULL
                WHERE device_id = :deviceId AND status = 'ISSUED'
                """).param("deviceId", deviceId).update();
    }

    /**
     * 보존 기간이 지난 행을 지운다(ERD 6장). 남은 난수는 모두 기한이 지났으므로 지워도 이전 허가값으로 열리지 않는다.
     *
     * <p>rental이 아직 확인하지 않은 해제의 행은 남긴다. 지우면 같은 요청이 다시 왔을 때 해제하지 않은 것처럼 답한다(F-SIM-07 A2).
     */
    public int deleteIssuedBefore(OffsetDateTime limit) {
        return jdbc.sql("""
                DELETE FROM unlock_attempt u
                WHERE u.nonce_issued_at < :limit
                  AND NOT EXISTS (
                      SELECT 1 FROM pending_event p
                      WHERE p.device_id = u.device_id AND p.event_seq IN (u.exec_event_seq, u.result_event_seq))
                """).param("limit", limit).update();
    }
}
