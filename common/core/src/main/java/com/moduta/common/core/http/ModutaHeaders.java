package com.moduta.common.core.http;

/** Gateway와 서비스가 주고받는 헤더 이름(공통 API·DB 규격 2.2, 3.2) */
public final class ModutaHeaders {

    public static final String REQUEST_ID = "X-Request-ID";
    public static final String TENANT_ID = "X-Tenant-ID";

    public static final String INTERNAL_SERVICE = "X-Internal-Service";
    public static final String INTERNAL_TOKEN = "X-Internal-Token";
    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    public static final String USER_ID = "X-User-ID";
    public static final String USER_ROLE = "X-User-Role";
    public static final String USER_TENANT_ID = "X-User-Tenant-ID";
    public static final String SESSION_ID = "X-Session-ID";
    public static final String SESSION_VERSION = "X-Session-Version";
    public static final String SESSION_TYPE = "X-Session-Type";
    public static final String SESSION_ABSOLUTE_EXPIRES_AT = "X-Session-Absolute-Expires-At";
    public static final String ACCOUNT_STATUS_VERSION = "X-Account-Status-Version";

    private ModutaHeaders() {}
}
