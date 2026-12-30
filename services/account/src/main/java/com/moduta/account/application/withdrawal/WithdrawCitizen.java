package com.moduta.account.application.withdrawal;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.LoginAudit;
import com.moduta.account.domain.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.*;

/** F-ACC-09 시민 회원 탈퇴. 원천별 요청 번호를 고정한 뒤 재연결에 쓰일 자료를 지운다. */
@Component
@RequiredArgsConstructor
class WithdrawCitizen {
    private final JdbcClient jdbc;
    private final WithdrawalSessions changes;
    private final WithdrawalEvents events;
    private final LoginAudit audit;

    void finish(SessionState state, String request, Instant now, boolean approved, boolean automatic) {
        String owner = state.accountId();
        if (approved) {
            closeMigrations(owner, request, now);
            events.confirm(owner, request, now);
            changes.end(state, now);
            jdbc.sql("DELETE FROM social_ticket WHERE account_id=?")
                    .param(owner)
                    .update();
            jdbc.sql("DELETE FROM social_link WHERE account_id=?").param(owner).update();
            jdbc.sql("DELETE FROM recovery_code WHERE account_id=?")
                    .param(owner)
                    .update();
            jdbc.sql("DELETE FROM used_refresh WHERE account_id=?").param(owner).update();
            jdbc.sql("DELETE FROM signup_proof WHERE account_id=?").param(owner).update();
            jdbc.sql("DELETE FROM first_login_application WHERE account_id=?")
                    .param(owner)
                    .update();
            jdbc.sql("DELETE FROM security_ticket WHERE account_id=?")
                    .param(owner)
                    .update();
            jdbc.sql("DELETE FROM citizen_profile WHERE account_id=?")
                    .param(owner)
                    .update();
            jdbc.sql("""
                DELETE FROM phone_challenge WHERE account_id=? AND created_at<date_trunc('day',cast(? AS timestamptz),'Asia/Seoul')
                    AND created_at<=cast(? AS timestamptz)-interval '60 seconds'
                """)
                    .params(owner, Timestamp.from(now), Timestamp.from(now))
                    .update();
            jdbc.sql("UPDATE phone_challenge SET account_id=NULL WHERE account_id=?")
                    .param(owner)
                    .update();
        } else {
            changes.restore(state, now);
            events.cancel(owner, request, now);
        }
        String action = approved ? "WITHDRAWAL_CONFIRMED" : "WITHDRAWAL_RESTORED";
        if (automatic) audit.systemChanged(action, owner, now);
        else audit.changed(action, owner, "CITIZEN", owner, null, now);
    }

    private void closeMigrations(String owner, String request, Instant now) {
        var sources = jdbc.sql("""
            SELECT s.tenant_id,s.source_id FROM migration_source s
            WHERE s.account_id=:owner OR (s.account_id IS NULL AND NOT s.is_closed AND EXISTS (
                SELECT FROM migration_receipt r JOIN migration_match m USING(tenant_id,source_id,check_id)
                JOIN citizen_profile p ON p.account_id=:owner AND p.phone_key=m.phone_key
                WHERE r.tenant_id=s.tenant_id AND r.source_id=s.source_id AND r.first_reason='WITHDRAWING'
                  AND r.closed_at IS NULL AND migration_identity_result(p,m)='MATCH'))
            ORDER BY s.tenant_id,s.source_id FOR UPDATE OF s
            """)
                .param("owner", owner)
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getString(2)))
                .list();
        for (var source : sources) {
            String tenant = source.getKey(), ref = source.getValue();
            jdbc.sql("""
                UPDATE migration_request SET withdrawal_id=?,status='CLOSED',closed_at=coalesce(closed_at,?),
                  hold_reason=NULL,held_at=NULL
                WHERE tenant_id=? AND source_id=? AND (account_id=? OR account_id IS NULL) AND withdrawal_id IS NULL
                """)
                    .params(request, Timestamp.from(now), tenant, ref, owner)
                    .update();
            // F-ACC-29 탈퇴 중 보류는 원 등록이 없어도 지역 통지와 재반영 차단의 근거가 필요하다.
            jdbc.sql("""
                INSERT INTO migration_request(request_id,tenant_id,migration_id,source_id,first_result,first_reason,
                    status,withdrawal_id,closed_at)
                SELECT r.request_id,r.tenant_id,r.migration_id,r.source_id,r.first_result,r.first_reason,
                    'CLOSED',?,?
                FROM migration_receipt r WHERE r.tenant_id=? AND r.source_id=? AND r.closed_at IS NULL
                AND r.first_result='HELD' AND r.first_reason='WITHDRAWING'
                AND NOT EXISTS (SELECT FROM migration_request q WHERE q.request_id=r.request_id)
                """).params(request, Timestamp.from(now), tenant, ref).update();
            // guard_migration은 종료가 확정된 행에 한해 검사 번호와 대조값 제거를 허용한다.
            jdbc.sql("""
                UPDATE migration_request SET account_id=NULL,check_id=NULL,input_hash=NULL
                WHERE tenant_id=? AND source_id=? AND withdrawal_id=?
                """).params(tenant, ref, request).update();
            jdbc.sql("""
                UPDATE migration_source SET is_closed=true,account_id=NULL,legacy_member_cipher=NULL,
                  phone_cipher=NULL,name_cipher=NULL,birth_date_cipher=NULL WHERE tenant_id=? AND source_id=? AND (account_id=? OR account_id IS NULL)
                """).params(tenant, ref, owner).update();
            jdbc.sql("DELETE FROM migration_match WHERE tenant_id=? AND source_id=?")
                    .params(tenant, ref)
                    .update();
        }
    }
}
