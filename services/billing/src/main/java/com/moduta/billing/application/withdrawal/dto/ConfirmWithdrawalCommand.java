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

    /** 이벤트의 발생 시각. 자동 재전송은 처음 값이고, account 담당자가 다시 보내면 보낸 시각이다(D-BIL-40) */
    private final OffsetDateTime occurredAt;
}
