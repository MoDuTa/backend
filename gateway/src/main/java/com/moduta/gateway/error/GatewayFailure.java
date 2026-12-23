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

    /** Gateway API 6장. 같은 HTTP 상태에서도 조치 방법이 다른 경우 오류 코드로 구분한다. */
    public String clientMessage() {
        return switch (code) {
            case "GWY_TENANT_ID_INVALID" -> "지역을 다시 선택해 주세요.";
            case "GWY_AUTH_REQUIRED" -> "로그인이 필요합니다.";
            case "GWY_TOKEN_EXPIRED" -> "로그인 상태를 확인해 주세요.";
            case "GWY_SESSION_ENDED", "GWY_ACCOUNT_STATUS_VERSION_MISSING" -> "다시 로그인해 주세요.";
            case "GWY_FORBIDDEN" -> "권한이 없습니다.";
            case "GWY_PASSWORD_CHANGE_REQUIRED" -> "비밀번호를 먼저 바꿔 주세요.";
            case "GWY_READY_CHECK_PENDING" -> "준비 확인을 기다리고 있습니다.";
            case "GWY_WITHDRAWAL_IN_PROGRESS" -> "탈퇴를 처리하고 있어 이용할 수 없습니다.";
            case "GWY_DRIVER_STOP_IN_PROGRESS" -> "계정 중지를 처리하고 있어 맡은 작업을 마무리하는 일만 할 수 있습니다.";
            case "GWY_TENANT_MISMATCH" -> "이 지역의 업무를 할 수 없습니다.";
            case "GWY_ROUTE_NOT_FOUND" -> "없는 경로입니다.";
            case "GWY_TENANT_NOT_FOUND" -> "없는 지역입니다.";
            case "GWY_TENANT_REMOVED" -> "운영이 끝난 지역입니다. 이용 내역은 내 이용 내역에서 볼 수 있습니다.";
            case "GWY_BODY_TOO_LARGE" -> "보낸 내용이 너무 큽니다.";
            case "GWY_RATE_LIMITED" -> "요청이 많습니다. 잠시 후 다시 시도해 주세요.";
            default -> "잠시 후 다시 시도해 주세요.";
        };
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
