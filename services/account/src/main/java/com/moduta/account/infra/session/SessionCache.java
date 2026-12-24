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
            local function sequence(value)
              if type(value) == 'string' and value:match('^%d+$') then value = tonumber(value) end
              if type(value) == 'number' and value >= 0 and value <= 9007199254740991 and value % 1 == 0 then
                return value
              end
            end

            -- DB가 해당 역할에 채운 값만 필수다. false와 0도 값이며 선택 필드의 생략과 null은 같다.
            local function current(old, source)
              if old.needsSourceCheck ~= nil and old.needsSourceCheck ~= false and old.needsSourceCheck ~= cjson.null then
                return false
              end
              if old.result == 'BLOCKED' then return true end
              if old.result ~= 'VALID' or source.result ~= 'VALID' then return false end
              for field, value in pairs(source) do
                if old[field] ~= value and not (value == cjson.null and old[field] == nil) then
                  return false
                end
              end
              return true
            end

            local before = redis.call('GET', KEYS[1])
            if before then
              local ok, old = pcall(cjson.decode, before)
              if ok and type(old) == 'table' then
                local no = sequence(old.recordNo)
                local incoming = tonumber(ARGV[1])
                if no and no > incoming then return -1 end
                -- 순번을 알 수 없는 변경 표시는 새 변경 준비로만 교체한다.
                if not no and old.needsSourceCheck == true and ARGV[4] == 'publish' then return -1 end
                if no == incoming and old.needsSourceCheck ~= true then
                  -- 같은 순번의 확정 기록은 prepare로 되돌리지 않는다. 복구는 publish만 한다.
                  if ARGV[4] == 'prepare' or current(old, cjson.decode(ARGV[2])) then return 0 end
                end
              end
            end
            redis.call('SET', KEYS[1], ARGV[2], 'EX', ARGV[3])
            return 1
            """, Long.class);

    @Override
    public boolean prepare(String accountId, long no) {
        return write(
                        accountId,
                        no,
                        Map.of("recordNo", no, "needsSourceCheck", true, "markedAt", clock.instant()),
                        86400L,
                        "prepare")
                == Write.APPLIED;
    }

    @Override
    public Write publish(Snapshot snapshot) {
        Instant end = snapshot.sessionAbsoluteExpiresAt();
        long ttl = end == null
                ? 86400L
                : Math.max(1, end.getEpochSecond() - clock.instant().getEpochSecond());
        return write(snapshot.accountId(), Objects.requireNonNull(snapshot.recordNo()), snapshot, ttl, "publish");
    }

    @Override
    public long staleMarker(String id, Instant cutoff) {
        var value = redis.opsForValue().get("account:session:" + id);
        if (value == null) return 0;
        try {
            var node = json.readTree(value);
            var no = node.path("recordNo");
            if (!node.path("needsSourceCheck").isBoolean()
                    || !node.path("needsSourceCheck").asBoolean(false)
                    || !no.isIntegralNumber()
                    || !no.canConvertToLong()
                    || !node.path("markedAt").isString()) return 0;
            long marker = no.asLong();
            if (marker <= 0 || marker >= 9_007_199_254_740_991L) return 0;
            var at = Instant.parse(node.path("markedAt").asString());
            return !at.isAfter(cutoff) ? marker : 0;
        } catch (tools.jackson.core.JacksonException | DateTimeException ex) {
            // 쓰기 경합 뒤 다시 읽은 표시를 해석할 수 없으면 DB 순번을 올리지 않는다.
            return 0;
        }
    }

    private Write write(String id, long no, Object value, long ttl, String operation) {
        Long result = redis.execute(
                WRITE,
                List.of("account:session:" + id),
                Long.toString(no),
                json.writeValueAsString(value),
                Long.toString(ttl),
                operation);
        if (result == null) throw new org.springframework.dao.DataRetrievalFailureException("세션 기록 결과 없음");
        return result == 1 ? Write.APPLIED : result == 0 ? Write.CURRENT : Write.NEWER;
    }
}
