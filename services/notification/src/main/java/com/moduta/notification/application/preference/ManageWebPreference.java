package com.moduta.notification.application.preference;

import static com.moduta.common.core.user.UserRole.BILLING_OPERATOR;
import static com.moduta.notification.domain.NotificationError.NTF_ACCOUNT_STATUS_VERSION_REQUIRED;

import com.moduta.notification.application.preference.dto.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-NTF-01 알림 수신 설정 */
@Service
@RequiredArgsConstructor
public class ManageWebPreference {
    private final JdbcClient jdbc;
    private final LockWebPreference lock;

    @Transactional
    public WebPreferenceResult execute(WebPreferenceCommand command) {
        if (command.getRole() == BILLING_OPERATOR && command.getAccountStatusVersion() == null) {
            throw NTF_ACCOUNT_STATUS_VERSION_REQUIRED.failure();
        }

        var enabled = command.getPopupEnabled();
        if (enabled == null) {
            var stored = jdbc.sql("SELECT is_popup_enabled FROM web_preference WHERE account_id = ?")
                    .param(command.getAccountId())
                    .query(Boolean.class)
                    .optional();
            return WebPreferenceResult.builder()
                    .popupEnabled(stored.orElse(true))
                    .defaultPreference(stored.isEmpty())
                    .build();
        }

        // 끄기와 모든 접속의 대기·재시도 종료는 trg_pref가 같은 트랜잭션에서 처리한다.
        // 첫 설정 전에도 최초 전달 대상을 잡은 거래(FOR SHARE)가 끝나야 방금 생긴 팝업까지 취소할 수 있다.
        if (!enabled) {
            // 접속 목록을 읽기 전에 새 접속 등록과 같은 잠금을 잡아 조회 뒤에 생기는 접속도 막는다.
            lock.execute(command.getAccountId());
            jdbc.sql("""
                SELECT connection_id FROM web_connection WHERE account_id=? AND closed_at IS NULL
                ORDER BY connection_id FOR UPDATE
                """).param(command.getAccountId()).query(String.class).list();
        }
        jdbc.sql("""
                INSERT INTO web_preference (account_id, is_popup_enabled) VALUES (?, ?)
                ON CONFLICT (account_id) DO UPDATE SET is_popup_enabled = EXCLUDED.is_popup_enabled
                WHERE web_preference.is_popup_enabled <> EXCLUDED.is_popup_enabled
                """).params(command.getAccountId(), enabled).update();
        return WebPreferenceResult.builder()
                .popupEnabled(enabled)
                .defaultPreference(false)
                .build();
    }
}
