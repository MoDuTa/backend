package com.moduta.rental.central.application.slot.dto;

import com.moduta.rental.central.domain.slot.BlockReason;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 다른 지역의 대여가 막고 있다는 복구 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RequestResendCommand {
    private final String userId;
    private final BlockReason blockReason;
    /** 막고 있는 대여의 지자체 */
    private final String originTenantId;

    private final String rentRequestId;
}
