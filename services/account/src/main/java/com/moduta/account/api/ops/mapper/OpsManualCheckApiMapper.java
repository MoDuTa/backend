package com.moduta.account.api.ops.mapper;

import com.moduta.account.application.manualcheck.InspectManualCheck;
import com.moduta.account.application.manualcheck.ManualCheckSummary;
import java.time.OffsetDateTime;
import lombok.Builder;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** F-ACC-31 수동 확인 건 조회·배정. 목록의 공개 항목에 상세 전용 항목을 더한다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface OpsManualCheckApiMapper {
    @Builder
    record Detail(
            String manualCheckId,
            String kind,
            String status,
            @Nullable String closeReason,
            String originRequestId,
            @Nullable String tenantId,
            @Nullable String assigneeAccountId,
            @Nullable String assigneeLoginId,
            long assignSeq,
            @Nullable String lastResult,
            @Nullable OffsetDateTime lastCheckedAt,
            int recheckCount,
            OffsetDateTime openedAt,
            @Nullable OffsetDateTime closedAt,
            String subjectAccountId,
            String originStatus,
            OffsetDateTime originAcceptedAt,
            @Nullable OffsetDateTime originConfirmedAt,
            @Nullable String rentalLock,
            @Nullable String billingLock,
            int autoCheckCount,
            @Nullable String note,
            @Nullable OffsetDateTime assignedAt) {
        @Override
        public String toString() {
            return "Detail[redacted]";
        }
    }

    Detail detail(InspectManualCheck.Detail source, ManualCheckSummary summary);
}
