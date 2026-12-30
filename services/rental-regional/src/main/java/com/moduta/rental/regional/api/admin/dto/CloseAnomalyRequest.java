package com.moduta.rental.regional.api.admin.dto;

import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-19 이상 건 확인 후 닫기 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CloseAnomalyRequest {

    @Size(max = 500)
    private @Nullable String memo;
}
