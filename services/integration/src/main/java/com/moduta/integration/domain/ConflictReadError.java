package com.moduta.integration.domain;

import com.moduta.common.core.error.*;
import lombok.*;

@Getter
@RequiredArgsConstructor
public enum ConflictReadError implements ErrorCode {
    ITG_FORBIDDEN(403, "지역 운영 예외를 조회할 권한이 없습니다."),
    ITG_STATE_BLOCKED(409, "운영 종료 후에만 조회할 수 있습니다."),
    ITG_UNAVAILABLE(503, "지역의 운영 예외를 확인할 수 없습니다.");
    private final int status;
    private final String message;

    public BusinessException failure() {
        return new BusinessException(this);
    }
}
