package com.moduta.billing.application.pass.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-15 이용권 사용 표시 해제. 실패로 끝난 대여 요청. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReleasePassUsageCommand {
    /** 이벤트 봉투의 지자체 번호 */
    private final String tenantId;

    private final String rentRequestId;
    private final String passId;

    /** 탈퇴 확정으로 회원 번호를 지운 요청이면 null */
    private final @Nullable String userId;
}
