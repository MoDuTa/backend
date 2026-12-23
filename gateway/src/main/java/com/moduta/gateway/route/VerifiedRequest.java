package com.moduta.gateway.route;

import com.moduta.gateway.session.VerifiedSession;
import org.jspecify.annotations.Nullable;

/** F-GWY-01 로그인 요청 및 F-GWY-02 공개 요청의 검증된 전달 정보 */
public record VerifiedRequest(
        String requestId,
        GatewayRules.Match match,
        String path,
        Destinations.Target target,
        @Nullable VerifiedSession session) {}
