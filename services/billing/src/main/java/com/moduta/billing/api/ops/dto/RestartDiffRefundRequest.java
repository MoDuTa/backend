package com.moduta.billing.api.ops.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-BIL-19 실패 확정 뒤 차액 환불 재시작 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RestartDiffRefundRequest {

    /** 상세에서 읽은, 실패가 확정된 시도 순번 */
    @NotNull
    @Min(1)
    private @Nullable Integer expectedAttemptSeq;

    @NotBlank
    @Size(max = 2000)
    private @Nullable String reason;

    @NotBlank
    @Size(max = 2000)
    private @Nullable String checkResult;
}
