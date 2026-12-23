package com.moduta.account.infra.session;

import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.domain.SessionState.Snapshot;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** F-ACC-20 세션·계정 상태 확인. 지연된 쓰기가 최신 세션이나 원본 확인 표시를 덮지 않게 한다. */
@Component
@RequiredArgsConstructor
public class SessionCache implements SessionReplica {
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final Clock clock;
    private static final DefaultRedisScript<Long> WRITE = new DefaultRedisScript<>("""
            local before = redis.call('GET',KEYS[1])
            if before then
              local old = cjson.decode(before)
              if old.recordNo > tonumber(ARGV[1]) then return -1 end
              if old.recordNo == tonumber(ARGV[1]) and not old.needsSourceCheck then return 0 end
            end
            redis.call('SET',KEYS[1],ARGV[2],'EX',ARGV[3])
            return 1
            """, Long.class);

    @Override
    public boolean prepare(String accountId, long no) {
        return write(
                        accountId,
                        no,
                        Map.of("recordNo", no, "needsSourceCheck", true, "markedAt", clock.instant()),
                        86400L)
                == Write.APPLIED;
    }

    @Override
    public Write publish(Snapshot snapshot) {
        Instant end = snapshot.sessionAbsoluteExpiresAt();
        long ttl = end == null
                ? 86400L
                : Math.max(1, end.getEpochSecond() - clock.instant().getEpochSecond());
        return write(snapshot.accountId(), Objects.requireNonNull(snapshot.recordNo()), snapshot, ttl);
    }

    @Override
    public long staleMarker(String id, Instant cutoff) {
        var value = redis.opsForValue().get("account:session:" + id);
        if (value == null) return 0;
        var node = json.readTree(value);
        if (!node.path("needsSourceCheck").asBoolean(false) || !node.hasNonNull("markedAt")) return 0;
        var at = json.treeToValue(node.get("markedAt"), Instant.class);
        return !at.isAfter(cutoff) ? node.path("recordNo").asLong(0) : 0;
    }

    private Write write(String id, long no, Object value, long ttl) {
        Long result = redis.execute(
                WRITE,
                List.of("account:session:" + id),
                Long.toString(no),
                json.writeValueAsString(value),
                Long.toString(ttl));
        if (result == null) throw new org.springframework.dao.DataRetrievalFailureException("세션 기록 결과 없음");
        return result == 1 ? Write.APPLIED : result == 0 ? Write.CURRENT : Write.NEWER;
    }
}
