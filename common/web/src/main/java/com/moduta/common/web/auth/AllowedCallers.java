package com.moduta.common.web.auth;

import com.moduta.common.core.service.ServiceModule;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 내부 API를 부를 수 있는 서비스. API 명세서의 호출자를 그대로 적는다.
 *
 * <p>{@code /internal/**}의 메서드나 클래스에 반드시 붙인다. 없으면 모든 호출을 거절한다. 메서드에 붙인 것이 먼저다.
 *
 * <p>{@code GATEWAY}는 Gateway가 직접 부르는 API(API-ACC-56 서명 공개키, API-ACC-57 세션 확인)에만 적는다. 바깥에서 온 {@code /internal} 요청은
 * Gateway가 경로 목록에 없어 막는다.
 */
@Documented
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface AllowedCallers {
    ServiceModule[] value();
}
