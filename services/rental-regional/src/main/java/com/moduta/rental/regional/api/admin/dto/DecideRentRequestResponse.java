package com.moduta.rental.regional.api.admin.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-21 결과 확인 중 대여 요청 처리 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DecideRentRequestResponse {

    private final String rentRequestId;
    private final String status;
    private final @Nullable DecidedRentalResponse rental;
    private final String decidedBy;
    private final OffsetDateTime decidedAt;
}
