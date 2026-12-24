package com.moduta.account.application.session.dto;

import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class CheckSessionCommand {
    private final String accountId;
    private final String sessionId;
    private final long sessionVersion;
}
