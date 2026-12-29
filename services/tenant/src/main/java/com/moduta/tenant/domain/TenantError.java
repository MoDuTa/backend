package com.moduta.tenant.domain;

import com.moduta.common.core.error.*;
import lombok.*;

@Getter
@RequiredArgsConstructor
public enum TenantError implements ErrorCode {
    TNT_DOCUMENT_REQUIRED(400, "공문 문서번호와 접수일을 입력해 주세요."),
    TNT_CONFIRM_TEXT_MISMATCH(400, "확인 문구가 지자체 번호와 다릅니다."),
    TNT_EFFECTIVE_AT_TOO_EARLY(409, "적용 시각이 너무 이릅니다. 가능한 첫 시각 이후로 지정해 주세요."),
    TNT_RESERVATION_CONFLICT(409, "예정이 이미 있거나 대상 예정이 바뀌었습니다."),
    TNT_RESERVATION_ALREADY_DUE(409, "적용 시각이 이미 되어 바꿀 수 없습니다."),
    TNT_REQUEST_NOT_FOUND(404, "요청을 찾을 수 없습니다."),
    TNT_PENDING_REQUEST_EXISTS(409, "처리를 기다리는 요청이 이미 있습니다."),
    TNT_STATUS_CHANGED(409, "처리하는 사이 상태가 바뀌었습니다. 새로 고쳐 확인해 주세요."),
    TNT_REQUEST_ALREADY_HANDLED(409, "이미 처리된 요청입니다."),
    TNT_MANAGER_NAME_REJECTED(400, "담당자 이름을 확인해 주세요."),
    TNT_FORBIDDEN(403, "이 작업을 할 권한이 없습니다."),
    TNT_STATUS_NOT_ALLOWED(409, "지금 상태에서는 할 수 없는 작업입니다."),
    TNT_VERSION_CONFLICT(409, "다른 사람이 먼저 바꿨습니다. 새로 고쳐 확인해 주세요."),
    TNT_DUPLICATE_TENANT(409, "같은 이름이나 공식 코드의 지자체가 있습니다."),
    TNT_PAST_RECORD_CONFIRM_REQUIRED(409, "정리 완료된 과거 기록과 겹칩니다. 공문과 대조해 확인해 주세요."),
    TNT_NUMBER_EXHAUSTED(409, "지자체 번호를 모두 썼습니다."),
    TNT_ISSUANCE_NOT_ALLOWED(409, "지금은 지자체 MASTER를 발급할 수 없습니다."),
    TNT_IDEMPOTENCY_KEY_CONFLICT(409, "같은 요청 값으로 다른 내용을 보냈습니다."),

    TNT_INVALID_INPUT(400, "입력값을 확인해 주세요."),
    TNT_TENANT_NOT_FOUND(404, "등록되지 않은 지자체입니다."),
    TNT_TENANT_SCOPE_DENIED(403, "관할 지자체만 조회할 수 있습니다."),
    TNT_CALLER_DENIED(403, "호출 권한이 없습니다."),
    TNT_SOURCE_UNAVAILABLE(503, "지자체 원본을 확인할 수 없습니다.");
    private final int status;
    private final String message;

    public BusinessException failure() {
        return new BusinessException(this);
    }
}
