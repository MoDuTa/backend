package com.moduta.common.core.idempotency;

import com.moduta.common.core.deployment.TenantId;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * 요청이 보낸 {@code Idempotency-Key}와, 같은 요청인지 가리는 데 본문과 함께 쓰는 값.
 *
 * @param value 1~80자
 * @param actor 검증한 인증 정보로 정한 주체
 * @param tenantId 대상 지자체
 * @param pathVariables 경로 변수
 */
public record IdempotencyKey(
        String value, RequestActor actor, @Nullable TenantId tenantId, SortedMap<String, String> pathVariables) {

    public static final int MAX_LENGTH = 80;

    public IdempotencyKey {
        if (value.isBlank() || value.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Idempotency-Key는 1~80자여야 합니다");
        }
    }

    public static IdempotencyKey of(
            String value, RequestActor actor, @Nullable TenantId tenantId, Map<String, String> pathVariables) {
        return new IdempotencyKey(value, actor, tenantId, new TreeMap<>(pathVariables));
    }
}
