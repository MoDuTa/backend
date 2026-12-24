package com.moduta.account.api.publicapi.dto;

import jakarta.validation.constraints.*;
import lombok.*;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LoginAdminRequest {
    @NotBlank
    @Size(min = 4, max = 40)
    private String loginId = "";

    @NotEmpty
    @Size(max = 64)
    private String password = "";
}
