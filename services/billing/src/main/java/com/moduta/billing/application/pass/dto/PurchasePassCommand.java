package com.moduta.billing.application.pass.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-BIL-02 이용권 구매 및 발급. 요청. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PurchasePassCommand {
    private final String userId;

    /** 시민이 보낸 요청 고유값. 회원 안에서 하나다 */
    private final String requestKey;

    private final String tenantId;
    private final String productId;

    /** 시민이 확인한 조건의 변경 순서 */
    private final long confirmedChangeSeq;
}
