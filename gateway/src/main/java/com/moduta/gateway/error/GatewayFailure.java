package com.moduta.gateway.error;

import lombok.Getter;

@Getter
public final class GatewayFailure extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final int status;
    private final String code;
    private final long retryAfter;

    public GatewayFailure(int status, String code) {
        this(status, code, 0);
    }

    public GatewayFailure(int status, String code, long retryAfter) {
        super(code);
        this.status = status;
        this.code = "GWY_" + code;
        this.retryAfter = retryAfter;
    }

    public static GatewayFailure unavailable() {
        return new GatewayFailure(503, "SESSION_CHECK_UNAVAILABLE");
    }

    public static GatewayFailure unauthorized() {
        return new GatewayFailure(401, "AUTH_REQUIRED");
    }

    public static GatewayFailure missing() {
        return new GatewayFailure(404, "ROUTE_NOT_FOUND");
    }
}
