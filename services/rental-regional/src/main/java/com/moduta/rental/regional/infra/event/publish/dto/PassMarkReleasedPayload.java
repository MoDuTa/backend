package com.moduta.rental.regional.infra.event.publish.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** EV-RNT-08 이용권 사용 표시 해제 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PassMarkReleasedPayload {
    private final String rentRequestId;
    private final String passId;
    /** 탈퇴 확정으로 회원 번호를 지운 대여 요청이면 null */
    private final @Nullable String userId;

    private final String failReason;
}
