package com.moduta.rental.regional.api.admin.dto;

import com.moduta.rental.regional.application.rent.dto.DecideRentRequestCommand.Decision;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-21 결과 확인 중 대여 요청 처리 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DecideRentRequestRequest {

    @NotNull
    private @Nullable Decision decision;

    @NotBlank
    @Size(max = 500)
    private @Nullable String memo;
}
