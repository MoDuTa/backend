package com.moduta.prediction.application.query.dto;

import com.moduta.prediction.domain.mileage.MileagePolicy;
import com.moduta.prediction.domain.refresh.PolicyPeriod;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 지금 유효한 마일리지 정책. 보류면 지급 여부와 금액이 null이고, AI가 0P로 정한 것은 false와 0이다(D-PRD-41). */
@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MileagePolicyResult {
    private final boolean held;
    private final @Nullable Boolean rentPaid;
    private final @Nullable Integer rentAmount;
    private final @Nullable Boolean returnPaid;
    private final @Nullable Integer returnAmount;
    private final OffsetDateTime validFrom;
    private final OffsetDateTime validUntil;

    public static MileagePolicyResult of(MileagePolicy policy, PolicyPeriod period) {
        return new MileagePolicyResult(
                false,
                policy.isRentPaid(),
                policy.rentAmount(),
                policy.isReturnPaid(),
                policy.returnAmount(),
                period.validFrom(),
                period.validUntil());
    }

    public static MileagePolicyResult held(PolicyPeriod period) {
        return new MileagePolicyResult(true, null, null, null, null, period.validFrom(), period.validUntil());
    }
}
