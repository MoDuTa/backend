package com.moduta.billing.application.succession.dto;

import com.moduta.billing.domain.succession.SourcePassStatus;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-23 이용권 승계. integration이 보낸 기존 이용권 한 장. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RequestSuccessionCommand {
    private final String successionRequestId;
    private final String userId;
    private final String tenantId;
    private final String sourceSystemId;
    private final String sourcePassId;
    private final String productName;
    private final boolean isUsed;
    private final @Nullable Integer rideMinutes;
    private final @Nullable Integer validDays;

    /** 원래 시작·만료 시각은 쓰기 시작한 이용권에만 있다. */
    private final @Nullable OffsetDateTime sourceStartedAt;

    private final @Nullable OffsetDateTime sourceExpiresAt;
    private final SourcePassStatus sourceStatus;
    private final List<String> unsupportedConditions;
}
