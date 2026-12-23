package com.moduta.station.infra.client;

import com.moduta.station.application.port.TenantStatusCache;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-01 시민 지도에서 대여소 찾기. Redis 장애나 해석할 수 없는 값은 원본으로 대조한다. */
@Slf4j
@Component
@RequiredArgsConstructor
class RedisTenantStatusCache implements TenantStatusCache {
    private final StringRedisTemplate redis;
    private final JsonMapper json;

    @Override
    public Optional<JsonNode> find(String tenantId) {
        try {
            String value = redis.opsForValue().get("tenant:status:" + tenantId);
            return value == null ? Optional.empty() : Optional.of(json.readTree(value));
        } catch (DataAccessException | JacksonException e) {
            log.debug(
                    "지도용 지자체 상태를 원본에서 확인합니다. 지역 {}, 사유 {}",
                    tenantId,
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
