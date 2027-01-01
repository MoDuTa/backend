package com.moduta.integration.domain;

import com.moduta.common.core.error.*;
import lombok.*;

@Getter
@RequiredArgsConstructor
public enum ProgressError implements ErrorCode {
    ITG_NOT_FOUND(404, "대상 예외가 없습니다."),
    ITG_ACTION_BLOCKED(409, "현재 상태에서는 해결할 수 없습니다."),
    ITG_INVALID_INPUT(400, "요청 항목을 확인해 주세요."),
    ITG_INVALID_CURSOR(400, "목록을 처음부터 다시 조회해 주세요."),
    ITG_FORBIDDEN(403, "선택한 지역의 본인 정보만 조회할 수 있습니다."),
    ITG_NO_ACTIVE_LINK(404, "조회할 이관 정보가 없습니다."),
    ITG_REGION_CLOSED(409, "운영이 종료된 지역입니다."),
    ITG_UNAVAILABLE(503, "이관 정보를 불러오지 못했습니다. 다시 조회해 주세요.");
    private final int status;
    private final String message;

    public BusinessException failure() {
        return new BusinessException(this);
    }
}
