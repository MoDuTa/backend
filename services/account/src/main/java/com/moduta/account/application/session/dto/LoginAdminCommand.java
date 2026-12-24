package com.moduta.account.application.session.dto;

import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoginAdminCommand {
    private final String loginId;
    private final String password;
}
