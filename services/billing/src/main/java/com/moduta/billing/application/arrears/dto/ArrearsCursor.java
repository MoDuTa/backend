package com.moduta.billing.application.arrears.dto;

import java.time.OffsetDateTime;
import java.util.Objects;

/**
 * 미납 목록을 이어 읽을 자리. 지자체 번호, 오래된 순서다.
 *
 * @param occurredAt 발생 시각
 */
public record ArrearsCursor(String tenantId, OffsetDateTime occurredAt, String arrearsId) {

    /** 서버가 준 커서면 비어 있는 값이 없다. */
    public ArrearsCursor {
        Objects.requireNonNull(tenantId);
        Objects.requireNonNull(occurredAt);
        Objects.requireNonNull(arrearsId);
    }
}
