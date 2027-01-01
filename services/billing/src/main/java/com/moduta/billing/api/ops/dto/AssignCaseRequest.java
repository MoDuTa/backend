package com.moduta.billing.api.ops.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-BIL-15 수동 확인 건 배정·재배정 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AssignCaseRequest {

    /** API-BIL-26이 준 계정 번호 */
    @NotBlank
    @Size(max = 40)
    private @Nullable String assigneeId;

    /** 목록에서 읽은 배정 변경 순서 */
    @NotNull
    @Min(0)
    private @Nullable Long expectedAssignSeq;
}
