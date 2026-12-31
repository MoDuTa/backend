package com.moduta.notification.domain;

import com.moduta.common.core.error.*;
import lombok.*;

/** F-NTF-01 알림 수신 설정 */
@Getter
@RequiredArgsConstructor
public enum NotificationError implements ErrorCode {
    NTF_INVALID_REQUEST(400, "요청 값을 확인해 주세요."),
    NTF_ACCOUNT_STATUS_VERSION_REQUIRED(403, "다시 로그인해 주세요."),
    NTF_SESSION_ENDED(409, "다시 로그인해 주세요.");
    private final int status;
    private final String message;

    public BusinessException failure() {
        return new BusinessException(this);
    }
}
