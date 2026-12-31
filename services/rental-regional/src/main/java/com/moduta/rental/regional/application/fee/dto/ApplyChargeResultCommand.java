package com.moduta.rental.regional.application.fee.dto;

import com.moduta.rental.regional.domain.rental.ChargeResult;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * billing의 요금 처리 결과
 *
 * @param rejectReason 최종 거절 사유. 반영 완료면 null
 * @param processedAt billing이 처리한 시각
 */
public record ApplyChargeResultCommand(
        String rentalId,
        int revision,
        ChargeResult result,
        @Nullable String rejectReason,
        OffsetDateTime processedAt) {}
