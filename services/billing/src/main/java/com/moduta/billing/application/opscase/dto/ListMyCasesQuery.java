package com.moduta.billing.application.opscase.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-21 본인 배정 건 목록. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListMyCasesQuery {
    private final String operatorId;

    /** 로그인 당시의 계정 상태 버전. Gateway가 주지 않았으면 null */
    private final @Nullable Long loginVersion;

    private final @Nullable CaseCursor after;
    private final int size;
}
