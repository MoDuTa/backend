package com.moduta.billing.application.withdrawal.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-BIL-13 회원 탈퇴 전 청구 확인. 요청. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class LockWithdrawalCommand {
    private final String userId;
    private final String withdrawalRequestId;

    /** account가 탈퇴를 접수한 시각. 새 요청과 앞 요청의 앞뒤를 가린다 */
    private final OffsetDateTime acceptedAt;
}
