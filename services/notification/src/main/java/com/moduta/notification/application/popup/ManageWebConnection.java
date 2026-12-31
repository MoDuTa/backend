package com.moduta.notification.application.popup;

import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.notification.domain.NotificationError.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.notification.application.popup.dto.*;
import com.moduta.notification.config.WebConnectionProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-NTF-03 알림 저장 및 전송. 동일 접속의 확인 시각 갱신과 전달 건 선점을 직렬화한다. */
@Service
@RequiredArgsConstructor
public class ManageWebConnection {
    private final BusinessNumbers numbers;
    private final WebConnectionProperties settings;
    private final WebConnectionStore connections;
    private final PopupStore popups;

    // 만료된 본인 접속은 404로 답해도 대기 건의 생략 기록을 남긴다.
    @Transactional(noRollbackFor = BusinessException.class)
    public WebConnectionResult execute(WebConnectionCommand command) {
        var version = command.getLoginStateVersion();
        if (command.getRole() == BILLING_OPERATOR && (version == null || version < 0 || version > 9007199254740991L))
            throw NTF_ACCOUNT_STATUS_VERSION_REQUIRED.failure();

        var connection = command.getConnectionId();
        if (connection == null) {
            var session = command.getSessionId();
            boolean regional = command.getRole() == TENANT_MASTER || command.getRole() == TENANT_GENERAL;
            if (session == null
                    || session.isBlank()
                    || session.length() > 40
                    || regional != (command.getTenantId() != null)
                    || "000".equals(command.getTenantId())
                    || (command.getRole() != BILLING_OPERATOR && version != null)) throw NTF_INVALID_REQUEST.failure();
            connection = numbers.next();
            connections.register(command, connection, settings.idleTimeoutSeconds());
        } else {
            if (!connections.lockOwned(command)) throw NTF_CONNECTION_NOT_FOUND.failure();
            if (!connections.refresh(connection, settings.idleTimeoutSeconds())) {
                popups.claim(command, false);
                throw NTF_CONNECTION_NOT_FOUND.failure();
            }
        }
        boolean enabled = connections.enabled(command.getAccountId());
        return WebConnectionResult.builder()
                .connectionId(connection)
                .popupEnabled(enabled)
                .pollIntervalSeconds(settings.pollIntervalSeconds())
                .idleTimeoutSeconds(settings.idleTimeoutSeconds())
                .popups(popups.claim(command, enabled))
                .build();
    }
}
