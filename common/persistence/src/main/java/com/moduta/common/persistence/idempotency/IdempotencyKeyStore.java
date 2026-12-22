package com.moduta.common.persistence.idempotency;

import com.moduta.common.core.idempotency.IdempotencyKey;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** {@code idempotency_key} 테이블(공통 API·DB 규격 10장) */
final class IdempotencyKeyStore {

    private static final String BY_KEY =
            " WHERE api_id = :apiId AND actor_type = :actorType AND actor_id = :actorId AND idempotency_key = :key";

    private final JdbcClient jdbc;

    IdempotencyKeyStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 저장된 요청. 확정된 결과가 없으면 {@code status}가 null이다. */
    record Stored(
            String requestHash,
            @Nullable Integer status,
            @Nullable String body) {}

    /**
     * 키를 차지한다. 같은 키를 다른 트랜잭션이 처리 중이면 그 트랜잭션이 끝날 때까지 기다린다.
     *
     * @return 새 키이거나 만료된 키여서 차지했으면 true
     */
    boolean claim(String apiId, IdempotencyKey key, String requestHash, Instant now, Instant expiresAt) {
        return jdbc.sql("""
                        INSERT INTO idempotency_key
                            (idempotency_key, api_id, actor_type, actor_id, request_hash, expires_at)
                        VALUES (:key, :apiId, :actorType, :actorId, :hash, :expiresAt)
                        ON CONFLICT (api_id, actor_type, actor_id, idempotency_key) DO UPDATE
                        SET request_hash = excluded.request_hash, response_status = NULL, response_body = NULL,
                            expires_at = excluded.expires_at
                        WHERE idempotency_key.expires_at <= :now
                        """)
                        .params(params(apiId, key))
                        .param("hash", requestHash)
                        .param("now", utc(now))
                        .param("expiresAt", utc(expiresAt))
                        .update()
                == 1;
    }

    Optional<Stored> find(String apiId, IdempotencyKey key, Instant now) {
        return jdbc.sql("SELECT request_hash, response_status, response_body FROM idempotency_key" + BY_KEY
                        + " AND expires_at > :now")
                .params(params(apiId, key))
                .param("now", utc(now))
                .query((row, number) -> new Stored(
                        row.getString("request_hash"),
                        row.getObject("response_status", Integer.class),
                        row.getString("response_body")))
                .optional();
    }

    void complete(String apiId, IdempotencyKey key, int status, @Nullable String body) {
        jdbc.sql("UPDATE idempotency_key SET response_status = :status, response_body = CAST(:body AS jsonb)" + BY_KEY)
                .params(params(apiId, key))
                .param("status", status)
                .param("body", body, Types.VARCHAR)
                .update();
    }

    private static Map<String, Object> params(String apiId, IdempotencyKey key) {
        Map<String, Object> params = new HashMap<>();
        params.put("apiId", apiId);
        params.put("key", key.value());
        params.put("actorType", key.actor().type().name());
        params.put("actorId", key.actor().id());
        return params;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /** 기한이 지난 키를 지운다. 고르는 사이 새 요청이 그 키를 다시 썼으면 남긴다. */
    int deleteExpired(Instant now, int limit) {
        return jdbc.sql("""
                DELETE FROM idempotency_key
                WHERE expires_at <= :now
                  AND ctid IN (SELECT ctid FROM idempotency_key WHERE expires_at <= :now LIMIT :limit)
                """).param("now", utc(now)).param("limit", limit).update();
    }
}
