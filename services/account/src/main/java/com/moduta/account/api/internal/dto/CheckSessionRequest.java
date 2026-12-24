package com.moduta.account.api.internal.dto;

import jakarta.validation.constraints.*;
import lombok.*;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CheckSessionRequest {
    @NotBlank
    @Size(min = 36, max = 36)
    private String accountId = "";

    @NotBlank
    @Size(min = 36, max = 36)
    private String sessionId = "";

    @NotNull
    @PositiveOrZero
    @Max(9007199254740991L)
    private Long sessionVersion = -1L;
}
