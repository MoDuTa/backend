package com.moduta.rental.central.application.history.dto;

import com.moduta.rental.central.domain.handover.HandoverVerification;
import com.moduta.rental.central.domain.history.RemainingRides;
import org.jspecify.annotations.Nullable;

/**
 * 인수 검증 결과. 검증 기록이 없으면 뒤의 둘이 모두 없다.
 *
 * @param verification 지금 전환된 차수. 없으면 가장 큰 차수
 * @param remaining 지금 남아 있는 이용 내역
 */
public record GetHandoverVerificationResult(
        String prevTenantId,
        @Nullable HandoverVerification verification,
        @Nullable RemainingRides remaining) {}
