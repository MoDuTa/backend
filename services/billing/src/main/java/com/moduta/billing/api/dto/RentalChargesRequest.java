package com.moduta.billing.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** API-BIL-08·09 대여별 청구 상태 조회 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RentalChargesRequest {

    @NotNull
    @Size(min = 1, max = 100)
    private List<@NotBlank @Size(max = 40) String> rentalIds = List.of();
}
