package com.moduta.tenant.infra.client;

import com.moduta.tenant.application.port.TenantStatusCache;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-13 Redis 지자체 상태 갱신·복구. 두 pod가 겹쳐도 최신 값의 비교와 저장을 한 번에 한다. */
@Component
public class RedisTenantStatusCache implements TenantStatusCache {
    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final long ttlMillis;

    public RedisTenantStatusCache(
            StringRedisTemplate redis, JsonMapper json, @Value("${moduta.tenant.status-ttl}") Duration ttl) {
        this.redis = redis;
        this.json = json;
        this.ttlMillis = ttl.toMillis();
        if (ttlMillis < 1) throw new IllegalArgumentException("지자체 상태 만료 시간은 1ms 이상이어야 합니다");
    }

    // 같은 번호라도 원본과 다른 값은 복구한다. 번호가 앞선 값은 만료도 연장하지 않는다.
    private static final DefaultRedisScript<Long> UPDATE = new DefaultRedisScript<>("""
            local raw = redis.pcall('GET', KEYS[1])
            if raw == ARGV[1] then
              return redis.call('PEXPIRE', KEYS[1], ARGV[2])
            end
            local function valid(n)
              return type(n) == 'number' and n >= 1 and n <= 9007199254740991 and n % 1 == 0
            end
            if type(raw) == 'string' then
              local ok, old = pcall(cjson.decode, raw)
              if ok and type(old) == 'table' and old.tenantId == ARGV[3]
                  and valid(old.appliedNo) and valid(old.latestChangeNo) and old.appliedNo <= old.latestChangeNo
                  and (old.appliedNo > tonumber(ARGV[4]) or old.latestChangeNo > tonumber(ARGV[5])) then
                return 0
              end
            end
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            return 1
            """, Long.class);

    @Override
    public void update(Snapshot snapshot) {
        var result = redis.execute(
                UPDATE,
                List.of("tenant:status:" + snapshot.tenantId()),
                json.writeValueAsString(snapshot),
                Long.toString(ttlMillis),
                snapshot.tenantId(),
                Long.toString(snapshot.appliedNo()),
                Long.toString(snapshot.latestChangeNo()));
        if (result == null) throw new DataRetrievalFailureException("지자체 상태 갱신 결과 없음");
    }
}
