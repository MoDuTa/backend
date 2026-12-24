package com.moduta.gateway.header;

import static com.moduta.common.core.http.ModutaHeaders.*;

import com.moduta.gateway.error.GatewayFailure;
import com.moduta.gateway.route.VerifiedRequest;
import java.util.*;
import org.springframework.http.HttpHeaders;

/** F-GWY-01 로그인 요청 처리. 클라이언트가 보낸 내부 인증값과 신뢰 헤더를 폐기한다. */
public final class TrustedHeaders {
    private TrustedHeaders() {}

    public static void replace(HttpHeaders h, VerifiedRequest request, String token) {
        var s = request.session();
        var tenant = request.target().tenantId();
        var rule = request.match().rule();
        for (String name : new ArrayList<>(h.headerNames())) {
            String key = name.toLowerCase(Locale.ROOT);
            if (key.startsWith("x-user-")
                    || key.startsWith("x-session-")
                    || key.startsWith("x-internal-")
                    || key.startsWith("x-forwarded-")
                    || Set.of(
                                    "authorization",
                                    "proxy-authorization",
                                    "forwarded",
                                    "cloudfront-viewer-address",
                                    "x-account-status-version",
                                    "x-tenant-id",
                                    "x-request-id",
                                    "host",
                                    "connection",
                                    "transfer-encoding",
                                    "upgrade")
                            .contains(key)) h.remove(name);
        }
        if (token.isBlank()) throw new GatewayFailure(503, "UPSTREAM_UNAVAILABLE");
        h.set(REQUEST_ID, request.requestId());
        h.set(INTERNAL_SERVICE, "gateway");
        h.set(INTERNAL_TOKEN, token);
        if (tenant != null) h.set(TENANT_ID, tenant);
        if (s == null) return;
        h.set(USER_ID, s.accountId());
        h.set(USER_ROLE, s.roleCode());
        if (s.tenantId() != null) h.set(USER_TENANT_ID, s.tenantId());
        h.set(SESSION_ID, s.sessionId());
        h.set(SESSION_VERSION, Long.toString(s.sessionVersion()));
        h.set(SESSION_ABSOLUTE_EXPIRES_AT, s.sessionAbsoluteExpiresAt().toString());
        if (rule.service().equals("report")) h.set(SESSION_TYPE, s.sessionType());
        if ("BILLING_OPERATOR".equals(s.roleCode()) && rule.billingVersion()) {
            if (s.loginStateVersion() == null) throw new GatewayFailure(403, "ACCOUNT_STATUS_VERSION_MISSING");
            h.set(ACCOUNT_STATUS_VERSION, s.loginStateVersion().toString());
        }
    }
}
