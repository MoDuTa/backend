package com.moduta.notification.domain;

import com.moduta.common.core.error.*;
import lombok.*;

/** F-NTF-01 알림 수신 설정, F-NTF-02 내 알림 확인 등 알림 서비스 공통 오류 */
@Getter
@RequiredArgsConstructor
public enum NotificationError implements ErrorCode {
    NTF_INVALID_REQUEST(400, "요청 값을 확인해 주세요."),
    NTF_ROLE_NOT_ALLOWED(403, "이 기능을 쓸 수 없는 계정입니다."),
    NTF_ACCOUNT_STATUS_VERSION_REQUIRED(403, "다시 로그인해 주세요."),
    NTF_CONNECTION_NOT_FOUND(404, "접속을 다시 등록해 주세요."),
    NTF_NOTIFICATION_NOT_FOUND(404, "확인할 수 없는 알림입니다."),
    NTF_NOTIFICATION_EXPIRED(404, "조회 기간이 지난 알림입니다. 처리할 업무는 해당 메뉴에서 확인해 주세요."),
    NTF_NOTICE_NOT_FOUND(404, "볼 수 없는 공지입니다."),
    NTF_NOTICE_REMOVED(404, "게시가 종료된 공지입니다."),
    NTF_NOTICE_SCOPE_REQUIRED(400, "중요 공지는 영향받는 지역·역할·대상을 지정해야 합니다."),
    NTF_NOTICE_NOT_DELETABLE(409, "약관·정책 공지는 여기서 내릴 수 없습니다."),
    NTF_IDEMPOTENCY_KEY_CONFLICT(409, "이전 요청과 내용이 다릅니다."),
    NTF_SESSION_ENDED(409, "다시 로그인해 주세요.");
    private final int status;
    private final String message;

    public BusinessException failure() {
        return new BusinessException(this);
    }
}
