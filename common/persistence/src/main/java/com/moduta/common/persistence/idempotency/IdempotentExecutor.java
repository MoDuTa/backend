package com.moduta.common.persistence.idempotency;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.error.ErrorCode;
import com.moduta.common.core.error.FixedErrorCode;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.persistence.idempotency.IdempotencyKeyStore.Stored;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 같은 멱등 키의 요청을 한 번만 처리하고, 다시 오면 처음 확정한 결과를 돌려준다(공통 API·DB 규격 3.2의 4번, 10장).
 *
 * <p>키 기록과 업무 변경을 한 트랜잭션에 넣는다. 그래서 동시에 온 같은 키는 먼저 온 쪽이 커밋할 때까지 기다렸다가 그 결과를 받고, 먼저 온 쪽이 실패하면 이어서 처리한다.
 *
 * <pre>{@code
 * // API-BIK-01
 * IdempotentResponse response = idempotent.execute("API-BIK-01", key, request, () ->
 *         IdempotentResponse.confirmed(201, ApiResponse.of(mapper.toResponse(registerBike.execute(command)))));
 * return ResponseEntity.status(response.status()).body(response.body());
 * }</pre>
 *
 * <p>업무 안에서 다른 서비스를 부르지 못한다(트랜잭션 안이다). 먼저 확인할 것이 있으면 {@link #find}로 저장된 결과를 본 뒤 부르고, 그다음 {@code execute}한다.
 */
public class IdempotentExecutor {

    private final IdempotencyKeyStore store;
    private final TransactionTemplate transaction;
    private final CommonErrorCodes codes;
    private final Clock clock;
    private final JsonMapper json;
    private final JsonMapper canonicalJson;
    private final Duration retention;

    IdempotentExecutor(
            IdempotencyKeyStore store,
            TransactionTemplate transaction,
            CommonErrorCodes codes,
            Clock clock,
            JsonMapper json,
            JsonMapper canonicalJson,
            Duration retention) {
        this.store = store;
        this.transaction = transaction;
        this.codes = codes;
        this.clock = clock;
        this.json = json;
        this.canonicalJson = canonicalJson;
        this.retention = retention;
    }

    /**
     * 처음 온 키면 처리하고, 확정된 결과가 있으면 그것을 돌려준다.
     *
     * @param apiId API 번호({@code API-BIK-01})
     * @param key 컨트롤러가 매개변수로 받은 키
     * @param request 요청 본문. 같은 키에 다른 본문이 오면 거절한다
     * @param action 기능 호출. 던진 {@link BusinessException}은 최종 거절({@link ErrorCode#isFinal})일 때만 고정한다
     */
    public IdempotentResponse execute(
            String apiId, IdempotencyKey key, @Nullable Object request, Supplier<IdempotentResponse> action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("멱등 처리는 트랜잭션 밖에서 시작해야 합니다. 최종 거절을 따로 저장할 수 없습니다");
        }
        String hash = hash(key, request);
        try {
            return transaction.execute(status -> {
                IdempotentResponse stored = claimOrReplay(apiId, key, hash);
                return stored != null ? stored : process(apiId, key, action);
            });
        } catch (ReplayedRejection e) {
            throw e;
        } catch (BusinessException e) {
            // 업무와 함께 키도 되돌렸으므로 다시 남긴다. 최종 거절이 아니면 결과를 비워 두어 다시 판정하게 한다
            Optional<IdempotentResponse> earlier = transaction.execute(status -> {
                IdempotentResponse stored = claimOrReplay(apiId, key, hash);
                if (stored == null && e.getErrorCode().isFinal()) {
                    store.complete(apiId, key, e.getErrorCode().getStatus(), rejection(e));
                }
                return Optional.ofNullable(stored);
            });
            if (earlier.isPresent()) {
                // 되돌린 사이에 같은 키의 다른 요청이 먼저 확정했다
                return earlier.get();
            }
            throw e;
        }
    }

    /** 확정된 결과가 있으면 돌려준다. 키를 차지하지 않으므로 뒤이어 반드시 {@link #execute}를 부른다. */
    public Optional<IdempotentResponse> find(String apiId, IdempotencyKey key, @Nullable Object request) {
        return store.find(apiId, key, clock.instant()).flatMap(stored -> {
            requireSameRequest(stored, hash(key, request));
            return Optional.ofNullable(replay(stored));
        });
    }

    /** 키를 차지했거나 아직 확정된 결과가 없으면 null을, 이미 확정된 결과가 있으면 그것을 돌려준다. */
    private @Nullable IdempotentResponse claimOrReplay(String apiId, IdempotencyKey key, String hash) {
        Instant now = clock.instant();
        if (store.claim(apiId, key, hash, now, now.plus(retention))) {
            return null;
        }
        Stored stored = store.find(apiId, key, now)
                .orElseThrow(() -> new IllegalStateException("차지하지 못한 멱등 키가 없습니다: " + apiId));
        requireSameRequest(stored, hash);
        return replay(stored);
    }

    private IdempotentResponse process(String apiId, IdempotencyKey key, Supplier<IdempotentResponse> action) {
        IdempotentResponse response = action.get();
        if (response.isConfirmed()) {
            Object body = response.body();
            store.complete(apiId, key, response.status(), body == null ? null : json.writeValueAsString(body));
        }
        // 확정되지 않은 결과는 저장하지 않는다. 키와 요청 해시는 남아 같은 키의 다른 요청을 가려낸다
        return response;
    }

    private void requireSameRequest(Stored stored, String hash) {
        if (!stored.requestHash().equals(hash)) {
            throw new ReplayedRejection(codes.get(CommonError.KEY_CONFLICT));
        }
    }

    private @Nullable IdempotentResponse replay(Stored stored) {
        Integer status = stored.status();
        if (status == null) {
            return null;
        }
        JsonNode body = stored.body() == null ? null : json.readTree(stored.body());
        if (status >= 400 && body != null) {
            throw new ReplayedRejection(new FixedErrorCode(
                    body.path("code").asString(), status, body.path("message").asString(), true));
        }
        return IdempotentResponse.confirmed(status, body);
    }

    /** 요청 번호는 다시 온 요청의 것으로 답해야 하므로 저장하지 않는다. */
    private String rejection(BusinessException e) {
        return json.writeValueAsString(
                Map.of("code", e.getErrorCode().name(), "message", String.valueOf(e.getMessage())));
    }

    private String hash(IdempotencyKey key, @Nullable Object request) {
        Map<String, Object> content = new HashMap<>();
        if (key.tenantId() != null) {
            content.put("tenantId", key.tenantId().value());
        }
        content.put("path", key.pathVariables());
        if (request != null) {
            content.put("body", request);
        }
        try {
            byte[] text = canonicalJson.writeValueAsString(content).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 이미 정해진 거절. 다시 저장하지 않는다. */
    private static final class ReplayedRejection extends BusinessException {

        private static final long serialVersionUID = 1L;

        ReplayedRejection(ErrorCode errorCode) {
            super(errorCode);
        }
    }
}
