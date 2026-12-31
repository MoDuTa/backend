package com.moduta.billing.domain.charge;

import org.jspecify.annotations.Nullable;

/**
 * rental이 확정 차수 하나에 담아 보낸 내용.
 *
 * @param tenantId 이벤트에 담긴 지자체 번호
 * @param amount 이 차수의 전체 확정 요금(원)
 * @param correctionCause 차수 2 이상에서 rental이 준 정정 원인
 */
public record ChargeRevisionContent(
        String rentalId,
        long revision,
        String tenantId,
        int amount,
        String endReason,
        @Nullable String correctionCause,
        boolean isNoChargeEnd) {}
