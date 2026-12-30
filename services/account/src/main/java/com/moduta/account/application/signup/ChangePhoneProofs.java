package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.ACC_CODE_NOT_VERIFIED;

import com.moduta.account.domain.AccountInputs;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-32 시민 전화번호 변경. 최종 등록 때 쓸 증표를 소비하지 않고 발급 근거만 확인한다. */
@Component
@RequiredArgsConstructor
class ChangePhoneProofs {
    private final JdbcClient jdbc;

    record Subject(
            String account,
            long version,
            Instant expiresAt,
            @Nullable Instant loginAt) {
        void requireValid(Instant now) {
            if (!now.isBefore(expiresAt) || (loginAt != null && now.isAfter(loginAt.plusSeconds(600)))) {
                throw ACC_CODE_NOT_VERIFIED.failure();
            }
        }
    }

    Subject lock(String hash, String flow) {
        // 로그인과 자격 변경도 계정을 먼저 잠근다. 잠금 대기 중 교체된 증표는 아래에서 다시 확인한다.
        var owner = jdbc.sql("""
                SELECT a.account_id,a.credential_version,p.phone_key IS NULL
                FROM account a JOIN citizen_profile p USING(account_id)
                WHERE a.role_code='CITIZEN' AND a.status='ACTIVE'
                  AND a.account_id IN (
                    SELECT account_id FROM security_ticket WHERE ticket_hash=:hash AND stage='REAUTH' AND purpose='CHANGE'
                    UNION ALL SELECT account_id FROM signup_proof WHERE proof_hash=:hash AND proof_type='REPHONE')
                FOR UPDATE OF a,p
                """)
                .param("hash", hash)
                .query((r, n) -> new Owner(r.getString(1), r.getLong(2), r.getBoolean(3)))
                .optional()
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
        return owner.detached() ? rephone(owner, hash) : reauthenticated(owner, hash, flow);
    }

    private record Owner(String id, long version, boolean detached) {}

    private Subject rephone(Owner owner, String hash) {
        // 서버 시계로 만료를 계산했던 기존 확인값도 발급 후 10분까지만 인정한다.
        return jdbc.sql("""
                SELECT least(expires_at,created_at + interval '10 minutes') FROM signup_proof
                WHERE proof_hash=? AND proof_type='REPHONE' AND status='ISSUED' AND account_id=? AND subject_key=?
                FOR UPDATE
                """)
                .params(hash, owner.id(), AccountInputs.digest(owner.id() + "/" + owner.version()))
                .query((r, n) -> new Subject(
                        owner.id(), owner.version(), r.getTimestamp(1).toInstant(), null))
                .optional()
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
    }

    private Subject reauthenticated(Owner owner, String hash, String flow) {
        // 공개 경로에는 로그인 헤더가 없다. 증표가 가리키는 세션과 소셜 연결이 여전히 유효해야 한다.
        return jdbc.sql("""
                SELECT t.expires_at,s.absolute_expires_at,s.login_at
                FROM security_ticket t JOIN account a USING(account_id)
                JOIN login_session s ON s.account_id=a.account_id AND s.session_version=a.session_version
                  AND s.session_id=t.session_id
                WHERE t.ticket_hash=? AND t.stage='REAUTH' AND t.purpose='CHANGE'
                  AND t.account_id=? AND t.credential_version=?
                  AND (t.flow_id IS NULL OR (lower(t.flow_id)=? AND EXISTS (
                      SELECT 1 FROM social_link l WHERE l.account_id=t.account_id AND l.provider=t.provider
                        AND l.subject_key=t.subject_key AND l.created_at=t.linked_at)))
                FOR UPDATE OF t,s
                """)
                .params(hash, owner.id(), owner.version(), flow)
                .query((r, n) -> {
                    var ticket = r.getTimestamp(1).toInstant();
                    var session = r.getTimestamp(2).toInstant();
                    return new Subject(
                            owner.id(),
                            owner.version(),
                            ticket.isBefore(session) ? ticket : session,
                            r.getTimestamp(3).toInstant());
                })
                .optional()
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
    }
}
