package com.moduta.billing.application.arrears.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-06 미납 요금 납부. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PayArrearsCommand {
    private final String userId;

    /** 시민이 보낸 요청 고유값 */
    private final String requestKey;

    private final String tenantId;

    /** 납부할 미납. 정하지 않으면 그 지자체의 본인 미납 전체 */
    private final @Nullable List<String> arrearsIds;
}
