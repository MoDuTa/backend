package com.moduta.rental.central.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-51 탈퇴 잠금 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class LockWithdrawalResponse {
    private final String result;
    private final @Nullable String rejectCode;

    /** 같은 번호로 다시 와도 같은 거절인지. 이미 끝난 탈퇴 요청일 때만 참이다. */
    @JsonProperty("isFinal")
    private final boolean finalResult;

    private final @Nullable OffsetDateTime lockedAt;
}
