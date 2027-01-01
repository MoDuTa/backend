package com.moduta.notification.application.preference;

import static com.moduta.notification.domain.NotificationError.NTF_SESSION_ENDED;

import com.moduta.notification.application.preference.dto.AppPreferenceCommand;
import com.moduta.notification.domain.PushTokenProtection.ProtectedToken;
import java.time.OffsetDateTime;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-NTF-01 알림 수신 설정. guard_device와 같은 세션 잠금을 잡고 기기별 최초 저장도 직렬화한다. */
@Repository
@RequiredArgsConstructor
class PreferenceStore {
    private final JdbcClient jdbc;

    record State(
            String choice,
            String permission,
            long revision,
            boolean blocked,
            @Nullable OffsetDateTime registeredUntil) {}

    void lock(AppPreferenceCommand c) {
        // F-NTF-04 탈퇴 차단과 최초 등록이 서로를 못 본 채 커밋하는 것을 막는다.
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,4001))")
                .param(c.getAccountId())
                .query()
                .singleRow();
        if (c.getSessionId() != null) {
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,4002))")
                    .param(c.getSessionId())
                    .query()
                    .singleRow();
        }
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,4003))")
                .param(c.getDeviceId())
                .query()
                .singleRow();
    }

    // 첫 등록 전에는 device_cursor가 없다. 다른 계정의 선택은 읽지 않고 마지막 순서만 대조한다.
    State read(AppPreferenceCommand c) {
        return jdbc.sql("""
SELECT coalesce(p.choice,'UNSET'), coalesce(p.os_permission,'UNKNOWN'),
       coalesce(d.revision,(SELECT max(revision) FROM app_preference WHERE device_id=:device),0),
       EXISTS(SELECT FROM account_block WHERE account_id=:account)
       OR EXISTS(SELECT FROM session_block WHERE account_id=:account AND session_id=:session),
       r.absolute_expires_at
FROM (VALUES(1)) AS base(n)
LEFT JOIN app_preference p ON p.account_id=:account AND p.device_id=:device
LEFT JOIN device_cursor d ON d.device_id=:device
LEFT JOIN push_registration r ON r.device_id=p.device_id AND r.account_id=p.account_id
 AND r.session_id=:session AND r.absolute_expires_at>clock_timestamp()
 AND p.choice='ON' AND p.os_permission='GRANTED' AND NOT d.is_revoked
""")
                .param("account", c.getAccountId())
                .param("device", c.getDeviceId())
                .param("session", c.getSessionId())
                .query((rs, row) -> new State(
                        rs.getString(1),
                        rs.getString(2),
                        rs.getLong(3),
                        rs.getBoolean(4),
                        rs.getObject(5, OffsetDateTime.class)))
                .single();
    }

    void save(AppPreferenceCommand c, String choice) {
        jdbc.sql("""
INSERT INTO app_preference(account_id,device_id,choice,os_permission,revision)
VALUES (?,?,?,?,?)
ON CONFLICT(account_id,device_id) DO UPDATE SET choice=excluded.choice,
 os_permission=excluded.os_permission,revision=excluded.revision
""")
                .params(
                        c.getAccountId(),
                        c.getDeviceId(),
                        choice,
                        Objects.requireNonNull(c.getOsPermission()),
                        c.getRevision())
                .update();
    }

    void keepCurrentOnly(AppPreferenceCommand c, boolean validSession) {
        if (validSession) {
            jdbc.sql("""
DELETE FROM push_registration WHERE device_id=? AND
(account_id<>? OR session_id<>? OR absolute_expires_at<=clock_timestamp())
""")
                    .params(c.getDeviceId(), c.getAccountId(), Objects.requireNonNull(c.getSessionId()))
                    .update();
        } else {
            jdbc.sql("DELETE FROM push_registration WHERE device_id=?")
                    .param(c.getDeviceId())
                    .update();
        }
        // 등록할 때는 트리거가 엄격한 증가를 검사하므로 등록하지 않은 요청에서만 직접 올린다.
        jdbc.sql("UPDATE device_cursor SET revision=? WHERE device_id=? AND revision<?")
                .params(c.getRevision(), c.getDeviceId(), c.getRevision())
                .update();
    }

    boolean replace(AppPreferenceCommand c, ProtectedToken token) {
        // 잠금을 기다리며 세션이 끝나면 다른 기기의 동일 토큰 삭제도 함께 되돌린다.
        jdbc.sql("SAVEPOINT replace_registration").update();
        try {
            insertRegistration(c, token);
            jdbc.sql("RELEASE SAVEPOINT replace_registration").update();
            return true;
        } catch (DataIntegrityViolationException failure) {
            jdbc.sql("ROLLBACK TO SAVEPOINT replace_registration").update();
            if (read(c).blocked()) throw NTF_SESSION_ENDED.failure();
            if (jdbc.sql("SELECT clock_timestamp() >= ?")
                    .param(Objects.requireNonNull(c.getExpiresAt()))
                    .query(Boolean.class)
                    .single()) return false;
            throw failure;
        }
    }

    private void insertRegistration(AppPreferenceCommand c, ProtectedToken token) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,4004))")
                .param(token.getKey())
                .query()
                .singleRow();
        // 서로 토큰을 맞바꾸는 갱신도 같은 순서로 기존 행을 잠근 뒤 연결을 교체한다.
        jdbc.sql("""
SELECT device_id FROM push_registration WHERE device_id=? OR token_key=? ORDER BY device_id FOR UPDATE
""")
                .params(c.getDeviceId(), token.getKey())
                .query(String.class)
                .list();
        jdbc.sql("DELETE FROM push_registration WHERE device_id=? OR token_key=?")
                .params(c.getDeviceId(), token.getKey())
                .update();
        jdbc.sql("""
INSERT INTO push_registration(device_id,account_id,session_id,absolute_expires_at,token_key,token_cipher,revision)
VALUES(?,?,?,?,?,?,?)
""")
                .params(
                        c.getDeviceId(),
                        c.getAccountId(),
                        Objects.requireNonNull(c.getSessionId()),
                        Objects.requireNonNull(c.getExpiresAt()),
                        token.getKey(),
                        token.getCipher(),
                        c.getRevision())
                .update();
    }
}
