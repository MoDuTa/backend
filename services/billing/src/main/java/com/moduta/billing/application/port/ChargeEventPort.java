package com.moduta.billing.application.port;

import com.moduta.billing.domain.charge.ChargeRejectReason;
import com.moduta.billing.domain.charge.ChargeRevision;
import com.moduta.billing.domain.charge.RentalCharge;
import java.time.OffsetDateTime;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** 요금 처리 결과를 rental에 알린다. 업무 변경과 같은 트랜잭션에서 부른다. */
public interface ChargeEventPort {

    /** 요금 처리 결과(EV-BIL-01). 같은 차수의 결과는 다시 보내도 같다. */
    void publishProcessed(ProcessedCharge charge);

    /**
     * 처리를 끝낸 확정 차수 하나.
     *
     * @param result 반영 완료 {@code APPLIED}, 최종 거절 {@code REJECTED}
     * @param rejectReason 최종 거절에만 있다
     * @param amount 그 차수로 받은 확정 요금(원)
     */
    record ProcessedCharge(
            String rentalId,
            long revision,
            String tenantId,
            String userId,
            String result,
            @Nullable String rejectReason,
            int amount,
            OffsetDateTime processedAt) {

        /** 반영했거나 최종 거절한 차수의 결과를 만든다. 보관 중인 차수에는 처리 시각이 없어 만들 수 없다. */
        public static ProcessedCharge of(RentalCharge charge, ChargeRevision revision) {
            @Nullable ChargeRejectReason rejectReason = revision.getRejectReason();
            return new ProcessedCharge(
                    revision.getRentalId(),
                    revision.getRevision(),
                    revision.getTenantId(),
                    charge.getUserId(),
                    revision.getResult().name(),
                    rejectReason == null ? null : rejectReason.name(),
                    revision.getAmount(),
                    Objects.requireNonNull(revision.getProcessedAt()));
        }
    }
}
