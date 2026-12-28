package com.moduta.simulator.domain.device;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 세션 키 요청에서 실행한 요청 증명(ERD 3.5) */
@Repository
@RequiredArgsConstructor
public class SessionRequestRepository {

    private final JdbcClient jdbc;

    public @Nullable SessionRequest find(String deviceId, String rentalId, SessionProof proof) {
        return jdbc.sql("""
                SELECT request_type, proof_tag, evidence_body, evidence_signature
                FROM session_request WHERE device_id = :deviceId AND rental_id = :rentalId AND proof_nonce = :nonce
                """)
                .param("deviceId", deviceId)
                .param("rentalId", rentalId)
                .param("nonce", proof.getNonce())
                .query((rs, row) -> new SessionRequest(
                        SessionRequestType.valueOf(rs.getString("request_type")),
                        rs.getBytes("proof_tag"),
                        new SignedValue(rs.getBytes("evidence_body"), rs.getBytes("evidence_signature"))))
                .optional()
                .orElse(null);
    }

    /**
     * 요청 증명과 돌려줄 증거를 기록한다.
     *
     * @return 같은 난수를 이미 기록했으면 0. 이때 실행하지 않는다(D-SIM-27)
     */
    public int insertIfAbsent(
            String deviceId,
            String rentalId,
            SessionRequestType type,
            SessionProof proof,
            SignedValue evidence,
            OffsetDateTime now) {
        return jdbc.sql("""
                INSERT INTO session_request
                    (device_id, rental_id, proof_nonce, request_type, proof_tag, evidence_body, evidence_signature,
                     executed_at)
                VALUES (:deviceId, :rentalId, :nonce, :type, :tag, :body, :signature, :now)
                ON CONFLICT (device_id, rental_id, proof_nonce) DO NOTHING
                """)
                .param("deviceId", deviceId)
                .param("rentalId", rentalId)
                .param("nonce", proof.getNonce())
                .param("type", type.name())
                .param("tag", proof.getTag())
                .param("body", evidence.getPayload())
                .param("signature", evidence.getSignature())
                .param("now", now)
                .update();
    }

    /**
     * 보존 기간이 지난 요청 기록을 지운다. 같은 단말과 대여의 유효한 세션이 있으면 남긴다. 먼저 지우면 같은 증명으로 다시 풀린다(D-SIM-27).
     *
     * @param limit 이 시각보다 먼저 실행한 기록만 지운다
     * @param now 세션의 만료를 판정하는 DB 시각
     */
    public int deleteExecutedBefore(OffsetDateTime limit, OffsetDateTime now) {
        return jdbc.sql("""
                DELETE FROM session_request r
                WHERE r.executed_at < :limit
                  AND NOT EXISTS (SELECT 1 FROM device_session s
                                  WHERE s.device_id = r.device_id AND s.rental_id = r.rental_id
                                    AND s.session_key_enc IS NOT NULL AND s.expires_at >= :now)
                """).param("limit", limit).param("now", now).update();
    }
}
