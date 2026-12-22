package com.moduta.common.web.auth;

import org.jspecify.annotations.Nullable;

/** 본문에 지자체 번호가 있는 요청. 구현하면 {@code X-Tenant-ID}와 다른 요청을 컨트롤러 전에 거절한다(공통 API·DB 규격 3.2의 3번). */
public interface TenantScopedRequest {

    @Nullable
    String getTenantId();
}
