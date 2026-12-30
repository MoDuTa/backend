package com.moduta.rental.regional.application.rent.dto;

import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rental.RentalPeriod;
import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 대여 승인의 답. 이미 확정된 대여면 허가값과 세션 키가 없고 대여 정보가 있다. */
@Getter
@Builder
public class ApproveRentResult {

    /** 승인 결과(API-RNT-03 {@code result}) */
    public enum Type {
        PERMIT_ISSUED,
        CONFIRMED
    }

    private final Type result;
    private final String rentRequestId;
    private final @Nullable SignedText permit;
    private final @Nullable String sessionKey;
    private final @Nullable OffsetDateTime permitIssuedAt;
    private final @Nullable OffsetDateTime deliverBy;
    private final OffsetDateTime attemptDeadlineAt;
    private final String passId;
    private final int rideMinutes;
    private final @Nullable RentalPeriod rental;
}
