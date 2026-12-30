package com.moduta.rental.regional.domain.permit;

import com.moduta.rental.regional.domain.permit.PermitToken.IssuedPermit;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 허가 토큰과 허가값(ERD 3.3). 허가값은 서명 대상과 서명의 Base64를 마침표로 이어 저장한다. */
@Repository
@RequiredArgsConstructor
public class PermitTokenRepository {

    private static final char SEPARATOR = '.';

    private final JdbcClient jdbc;

    /** 토큰을 남긴다. 0이면 같은 요청의 같은 발급 번호를 다른 요청이 먼저 만들었다. */
    public int insertIfAbsent(PermitToken token) {
        return jdbc.sql("""
                INSERT INTO permit_token (request_id, issue_no, purpose, bike_no, server_key_id, token_issued_at)
                VALUES (:requestId, :issueNo, :purpose, :bikeNo, :serverKeyId, :issuedAt)
                ON CONFLICT (request_id, issue_no) DO NOTHING
                """)
                .param("requestId", token.requestId())
                .param("issueNo", token.issueNo())
                .param("purpose", token.purpose().name())
                .param("bikeNo", token.bikeNo())
                .param("serverKeyId", token.serverKeyId())
                .param("issuedAt", token.tokenIssuedAt())
                .update();
    }

    /** 그 요청의 토큰을 발급 번호 순서로 준다. 허가값도 이 순서로만 발급하므로 허가값이 있는 마지막 토큰이 마지막 허가값이다. */
    public List<PermitToken> findAll(String requestId) {
        return jdbc.sql("""
                SELECT request_id, issue_no, purpose, bike_no, server_key_id, token_issued_at,
                       encode(device_nonce, 'base64') AS device_nonce, permit_issued_at, permit_value
                FROM permit_token WHERE request_id = :requestId
                ORDER BY issue_no
                """)
                .param("requestId", requestId)
                .query((rs, row) -> toToken(rs))
                .list();
    }

    /** 그 단말 난수로 발급한 허가값의 발급 시각. 난수를 모르거나 발급한 적이 없으면 비어 있다. */
    public Optional<OffsetDateTime> findPermitIssuedAt(String requestId, @Nullable String deviceNonce) {
        return findAll(requestId).stream()
                .flatMap(token -> token.findPermit().stream())
                .filter(permit -> deviceNonce != null && permit.isFor(deviceNonce))
                .map(IssuedPermit::issuedAt)
                .findFirst();
    }

    /**
     * 허가값을 남긴다. 0이면 이 토큰이나 뒤 번호의 토큰으로 이미 허가값을 줬다.
     *
     * <p>늦게 온 앞 승인이 뒤 허가값보다 늦게 발급되면 마지막 허가값의 거절로 앞의 것까지 증명할 수 없다(D-RNT-217). 대여 요청을 잠그고 부른다.
     */
    public int savePermitIfAbsent(String requestId, int issueNo, IssuedPermit permit) {
        String value =
                permit.value().signedPayload() + SEPARATOR + permit.value().signature();
        return jdbc.sql("""
                UPDATE permit_token
                SET device_nonce = :nonce, permit_issued_at = :issuedAt, permit_value = :value
                WHERE request_id = :requestId AND issue_no = :issueNo AND device_nonce IS NULL
                  AND NOT EXISTS (
                      SELECT 1 FROM permit_token later
                      WHERE later.request_id = :requestId AND later.issue_no > :issueNo
                        AND later.device_nonce IS NOT NULL)
                """)
                .param("requestId", requestId)
                .param("issueNo", issueNo)
                .param("nonce", Base64.getDecoder().decode(permit.deviceNonce()))
                .param("issuedAt", permit.issuedAt())
                .param("value", value.getBytes(StandardCharsets.US_ASCII))
                .update();
    }

    private static PermitToken toToken(ResultSet rs) throws SQLException {
        return new PermitToken(
                rs.getString("request_id"),
                rs.getInt("issue_no"),
                PermitPurpose.valueOf(rs.getString("purpose")),
                rs.getString("bike_no"),
                rs.getString("server_key_id"),
                rs.getObject("token_issued_at", OffsetDateTime.class),
                toPermit(rs));
    }

    private static @Nullable IssuedPermit toPermit(ResultSet rs) throws SQLException {
        byte[] stored = rs.getBytes("permit_value");
        if (stored == null) {
            return null;
        }
        String value = new String(stored, StandardCharsets.US_ASCII);
        int separator = value.indexOf(SEPARATOR);
        return new IssuedPermit(
                rs.getString("device_nonce").replace("\n", ""),
                rs.getObject("permit_issued_at", OffsetDateTime.class),
                new SignedText(value.substring(0, separator), value.substring(separator + 1)));
    }
}
