package com.moduta.rental.regional.api.me.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-01 대여 사전 조회 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class IssueRentTicketRequest {

    @NotNull
    @Pattern(regexp = "[0-9]{3}-[0-9]{6}")
    private @Nullable String bikeNo;
}
