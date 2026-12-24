package com.moduta.tenant.infra.client;

import com.moduta.tenant.application.port.TenantStatusCache;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.ConcurrencyFailureException;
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

    // 비교할 번호가 없으면 원본을 다시 읽는다. 그 사이 다른 pod가 채웠다가 다시 유실된 경우도 구별한다.
    private static final long RELOAD = -1;
    private static final DefaultRedisScript<Long> UPDATE = new DefaultRedisScript<>("""
            local raw = redis.pcall('GET', KEYS[1])
            if raw == ARGV[1] then
              return redis.call('PEXPIRE', KEYS[1], ARGV[2])
            end
            local function valid(n)
              return type(n) == 'number' and n >= 1 and n <= 9007199254740991 and n % 1 == 0
            end
            local function version()
              if type(raw) ~= 'string' then return nil end
              local ok, old = pcall(cjson.decode, raw)
              if ok and type(old) == 'table' and old.tenantId == ARGV[3]
                  and valid(old.appliedNo) and valid(old.latestChangeNo) and old.appliedNo <= old.latestChangeNo then
                return old
              end
            end
            local old = version()
            if old then
              if old.appliedNo > tonumber(ARGV[4]) or old.latestChangeNo > tonumber(ARGV[5]) then return 0 end
            elseif ARGV[7] == 'update' then
              redis.call('SET', KEYS[2], ARGV[6], 'PX', ARGV[2])
              return -1
            elseif redis.call('GET', KEYS[2]) ~= ARGV[6] then
              return -1
            else
              redis.call('DEL', KEYS[2])
            end
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            return 1
            """, Long.class);

    @Override
    public Optional<UUID> update(Snapshot snapshot) {
        UUID attempt = UUID.randomUUID();
        return write(snapshot, attempt, "update") == RELOAD ? Optional.of(attempt) : Optional.empty();
    }

    @Override
    public void initialize(Snapshot reloaded, UUID attempt) {
        if (write(reloaded, attempt, "initialize") == RELOAD)
            throw new ConcurrencyFailureException("지자체 상태 초기화 중 키가 다시 바뀌었습니다");
    }

    private long write(Snapshot snapshot, UUID attempt, String mode) {
        String key = "tenant:status:" + snapshot.tenantId();
        // 상태 키와 같은 Redis 슬롯에 임시 키를 두어 두 키를 한 스크립트에서 처리한다.
        var result = redis.execute(
                UPDATE,
                List.of(key, "tenant:status:refresh:{" + key + "}"),
                json.writeValueAsString(snapshot),
                Long.toString(ttlMillis),
                snapshot.tenantId(),
                Long.toString(snapshot.appliedNo()),
                Long.toString(snapshot.latestChangeNo()),
                attempt.toString(),
                mode);
        if (result == null) throw new DataRetrievalFailureException("지자체 상태 갱신 결과 없음");
        return result;
    }
}
