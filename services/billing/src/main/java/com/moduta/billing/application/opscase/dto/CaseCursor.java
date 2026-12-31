package com.moduta.billing.application.opscase.dto;

import java.time.OffsetDateTime;
import java.util.Objects;

/** 확인할 건의 목록을 이어 읽을 자리. 연 시각 순서다. */
public record CaseCursor(OffsetDateTime openedAt, String caseId) {

    /** 서버가 준 커서면 비어 있는 값이 없다. */
    public CaseCursor {
        Objects.requireNonNull(openedAt);
        Objects.requireNonNull(caseId);
    }
}
