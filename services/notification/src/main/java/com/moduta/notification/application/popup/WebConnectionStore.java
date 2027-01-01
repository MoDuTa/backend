package com.moduta.notification.application.popup;

import static com.moduta.notification.domain.NotificationError.NTF_CONNECTION_NOT_FOUND;

import com.moduta.notification.application.popup.dto.WebConnectionCommand;
import com.moduta.notification.application.preference.LockWebPreference;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-NTF-03 알림 저장 및 전송. 두 서버 모두 DB 시각으로 접속 기한을 계산한다. */
@Repository
@RequiredArgsConstructor
class WebConnectionStore {
    private final JdbcClient jdbc;
    private final LockWebPreference lock;

    void register(WebConnectionCommand c, String id, int timeout) {
        lock.execute(c.getAccountId());
        jdbc.sql("""
INSERT INTO web_connection(connection_id,account_id,role_code,tenant_id,session_id,login_state_version,
                           last_seen_at,expires_at,created_at)
SELECT ?,?,?,?,?,?,t,t + ? * interval '1 second',t FROM (SELECT clock_timestamp() t) clock
""")
                .param(id)
                .param(c.getAccountId())
                .param(c.getRole().name())
                .param(c.getTenantId())
                .param(c.getSessionId())
                .param(c.getLoginStateVersion())
                .param(timeout)
                .update();
    }

    boolean lockOwned(WebConnectionCommand c) {
        return jdbc.sql("""
SELECT connection_id FROM web_connection
WHERE connection_id=? AND account_id=? AND role_code=? AND tenant_id IS NOT DISTINCT FROM ?
  AND session_id=? AND login_state_version IS NOT DISTINCT FROM ?
FOR UPDATE
""")
                .param(c.getConnectionId())
                .param(c.getAccountId())
                .param(c.getRole().name())
                .param(c.getTenantId())
                .param(c.getSessionId())
                .param(c.getLoginStateVersion())
                .query(String.class)
                .optional()
                .isPresent();
    }

    boolean refresh(String id, int timeout) {
        try {
            return jdbc.sql("""
UPDATE web_connection SET last_seen_at=t, expires_at=t + ? * interval '1 second'
FROM (SELECT clock_timestamp() t) clock
WHERE connection_id=? AND closed_at IS NULL AND expires_at>t
""").param(timeout).param(id).update() == 1;
        } catch (DataIntegrityViolationException ex) {
            // 조건을 통과한 직후 guard_connection이 만료를 확인한 경우.
            var message = ex.getMostSpecificCause().getMessage();
            if (message != null && message.contains("closed or changed connection"))
                throw NTF_CONNECTION_NOT_FOUND.failure();
            throw ex;
        }
    }

    boolean enabled(String accountId) {
        return jdbc.sql("SELECT is_popup_enabled FROM web_preference WHERE account_id=?")
                .param(accountId)
                .query(Boolean.class)
                .optional()
                .orElse(true);
    }
}
