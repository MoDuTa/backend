package com.moduta.billing.application.arrears.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 한 지자체에서 본 이용자 한 명의 미납. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ArrearsUserResult {
    private final String userId;

    /** 미납 합계(원) */
    private final long unpaidAmount;

    private final long unpaidCount;

    /** 납부·취소된 미납도 센 최근 발생 시각. 미납이 있었던 적이 없으면 null */
    private final @Nullable OffsetDateTime lastOccurredAt;
}
