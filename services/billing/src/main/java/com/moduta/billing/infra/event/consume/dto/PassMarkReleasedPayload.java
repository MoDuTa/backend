package com.moduta.billing.infra.event.consume.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-RNT-08 이용권 사용 표시 해제. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PassMarkReleasedPayload {
    private @Nullable String rentRequestId;
    private @Nullable String passId;

    /** 탈퇴 확정으로 회원 번호를 지운 요청이면 null */
    private @Nullable String userId;
}
