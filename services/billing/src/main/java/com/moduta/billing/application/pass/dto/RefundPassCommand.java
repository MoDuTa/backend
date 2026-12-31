package com.moduta.billing.application.pass.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-BIL-04 이용권 환불. 요청. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RefundPassCommand {
    private final String userId;

    /** 시민이 보낸 요청 고유값. 회원 안에서 하나다 */
    private final String requestKey;

    private final String passId;
}
