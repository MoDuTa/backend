package com.moduta.gateway.session;

import java.time.Instant;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/** F-GWY-01 로그인이 필요한 요청 처리. 유효성 확인을 마친 세션만 라우팅에 사용한다. */
@Builder
public record VerifiedSession(
        String accountId,
        String roleCode,
        @Nullable String tenantId,
        String accountStatus,
        String sessionId,
        long sessionVersion,
        String sessionType,
        boolean isLogoutOnly,
        Instant sessionAbsoluteExpiresAt,
        @Nullable Long loginStateVersion) {}
