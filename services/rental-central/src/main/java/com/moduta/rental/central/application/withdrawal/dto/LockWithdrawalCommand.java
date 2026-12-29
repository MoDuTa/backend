package com.moduta.rental.central.application.withdrawal.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 탈퇴 잠금 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class LockWithdrawalCommand {
    private final String userId;
    private final String withdrawalRequestId;
    /** account가 탈퇴를 접수한 시각 */
    private final OffsetDateTime requestedAt;
}
