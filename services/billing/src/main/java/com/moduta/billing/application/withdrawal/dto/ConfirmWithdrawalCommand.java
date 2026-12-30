package com.moduta.billing.application.withdrawal.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-BIL-20 회원 탈퇴 취소와 확정(2단계). account에서 확정된 탈퇴 요청. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ConfirmWithdrawalCommand {
    private final String userId;
    private final String withdrawalRequestId;

    /** account가 탈퇴를 확정한 시각. 다시 보내도 처음 값이다 */
    private final OffsetDateTime confirmedAt;
}
