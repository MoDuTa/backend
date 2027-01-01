package com.moduta.billing.application.opscase.dto;

import com.moduta.billing.domain.opscase.AssignState;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-21 수동 확인 건의 배정 목록. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListCasesQuery {
    private final AssignState assignState;
    private final @Nullable CaseCursor after;
    private final int size;
}
