package com.moduta.common.web.user;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.user.UserRole;
import jakarta.servlet.http.HttpServletRequest;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 요청한 사람. Gateway가 검증해 넘긴 값이다. 컨트롤러 매개변수로 받는다.
 *
 * <p>로그인하지 않아도 되는 API는 {@code Optional<CurrentUser>}로 받는다.
 *
 * @param userId 계정 번호
 * @param role 역할. API별 허용 역할은 Gateway가 확인했으므로, 자료나 본문에 따라 갈리는 권한에만 쓴다
 * @param tenantId 소속 지자체. 지자체 관리자와 배송기사만 있다. 요청 대상 지자체와 다르다
 * @param sessionId 로그인 세션 번호
 * @param sessionVersion 로그인 세션 버전
 * @param sessionType 세션 종류. 신고 요청에만 온다
 * @param sessionAbsoluteExpiresAt 세션의 절대 만료 시각
 * @param accountStatusVersion 청구 운영 담당자의 수동 확인 요청에만 온다
 */
public record CurrentUser(
        String userId,
        UserRole role,
        @Nullable TenantId tenantId,
        @Nullable String sessionId,
        @Nullable Long sessionVersion,
        @Nullable String sessionType,
        @Nullable OffsetDateTime sessionAbsoluteExpiresAt,
        @Nullable Long accountStatusVersion) {

    /**
     * 신뢰 헤더에서 만든다. 로그인하지 않은 요청이면 null이다.
     *
     * @throws IllegalArgumentException 헤더의 형식이 틀렸을 때
     */
    public static @Nullable CurrentUser from(HttpServletRequest request) {
        String userId = request.getHeader(ModutaHeaders.USER_ID);
        if (userId == null) {
            return null;
        }
        String role = request.getHeader(ModutaHeaders.USER_ROLE);
        if (role == null) {
            throw new IllegalArgumentException("역할이 없습니다");
        }
        String tenantId = request.getHeader(ModutaHeaders.USER_TENANT_ID);
        return new CurrentUser(
                userId,
                UserRole.valueOf(role),
                tenantId == null ? null : new TenantId(tenantId),
                request.getHeader(ModutaHeaders.SESSION_ID),
                number(request.getHeader(ModutaHeaders.SESSION_VERSION)),
                request.getHeader(ModutaHeaders.SESSION_TYPE),
                time(request.getHeader(ModutaHeaders.SESSION_ABSOLUTE_EXPIRES_AT)),
                number(request.getHeader(ModutaHeaders.ACCOUNT_STATUS_VERSION)));
    }

    private static @Nullable Long number(@Nullable String value) {
        return value == null ? null : Long.valueOf(value);
    }

    private static @Nullable OffsetDateTime time(@Nullable String value) {
        try {
            return value == null ? null : OffsetDateTime.parse(value);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("시각 형식이 틀렸습니다", e);
        }
    }
}
