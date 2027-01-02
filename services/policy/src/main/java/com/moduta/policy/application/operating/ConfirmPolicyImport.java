package com.moduta.policy.application.operating;

import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.infra.client.TenantClient;
import com.moduta.policy.infra.client.TenantStatusCache;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-17 이관 정책 확정 (API-POL-22) */
@Service
@RequiredArgsConstructor
public class ConfirmPolicyImport {
    private static final String API = "API-POL-22";
    private final ImportReviews reviews;
    private final IdempotentExecutor keys;
    private final TenantClient tenant;
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final BusinessNumbers numbers;
    private final OperatingLedger ledger;
    private final JsonMapper json;

    public IdempotentResponse execute(
            CurrentUser actor, @Nullable String requestedTenant, JsonNode request, IdempotencyKey key) {
        String id = reviews.scope(actor, API, requestedTenant);
        if (request.has("tenantId"))
            reviews.scope(actor, API, request.path("tenantId").asString(""));
        var input = Map.of("tenantId", id, "request", request);
        var replay = keys.find(API, key, input);
        if (replay.isPresent()) return replay.get();

        var command = ImportConfirmation.parse(request);
        reviews.checkOwner(actor, id, command.base());
        long applied;
        try {
            var latest = reviews.latest(id);
            command.check(latest);
            applied = latest.appliedNo();
            checkTenant(id, applied);
        } catch (BusinessException e) {
            // 최초 조회와 사전 검증 사이에 같은 요청이 커밋됐으면 그 결과를 우선한다.
            return keys.find(API, key, input).orElseThrow(() -> e);
        }
        return keys.execute(API, key, input, () -> save(actor, id, command, applied));
    }

    private void checkTenant(String id, long applied) {
        TenantClient.Status status;
        try {
            status = tenant.status(id).data();
        } catch (RemoteCallException e) {
            if (Integer.valueOf(404).equals(e.getStatus()) && e.hasCode("TNT_TENANT_NOT_FOUND"))
                throw POL_TENANT_NOT_SAVABLE.failure();
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        } catch (RuntimeException e) {
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        }
        if (status == null
                || !id.equals(status.tenantId())
                || status.operationStatus() == null
                || status.flags() == null
                || !status.flags().path("isPolicySaveAllowed").isBoolean()
                || status.appliedNo() == null
                || status.appliedNo() < 1
                || status.latestChangeNo() == null
                || status.latestChangeNo() < status.appliedNo()
                || status.latestChangeNo() > 9007199254740991L
                || status.appliedAt() == null
                || status.checkedAt() == null
                || status.appliedAt().isAfter(status.checkedAt())) throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        TenantStatus state;
        try {
            state = TenantStatus.valueOf(status.operationStatus());
        } catch (IllegalArgumentException e) {
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        }
        if (!TenantStatusCache.consistent(state, status.flags(), status.ending())
                || (state == TenantStatus.ENDED) != (status.endedAt() != null)
                || (state == TenantStatus.ENDED && status.reservation() != null))
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        if (state != TenantStatus.READY
                || !status.flags().path("isPolicySaveAllowed").asBoolean()
                || status.appliedNo() != applied) throw POL_TENANT_NOT_SAVABLE.failure();
    }

    private IdempotentResponse save(CurrentUser actor, String id, ImportConfirmation command, long applied) {
        jdbc.sql("SELECT pg_advisory_xact_lock(24017,?)")
                .param(Integer.parseInt(id))
                .query()
                .singleRow();
        var latest = reviews.latest(id);
        command.check(latest);
        if (latest.appliedNo() != applied) throw POL_TENANT_NOT_SAVABLE.failure();

        var now = time.now().truncatedTo(ChronoUnit.MICROS).atOffset(OperatingChange.KST);
        var version = command.version(numbers.next(), now, latest);
        long next = command.order() + 1;
        ledger.registerImport(actor, id, version, command.base(), next);
        // guard_policy_import는 같은 트랜잭션에서 만든 버전과 REGISTER 원장까지 대조한다.
        int updated = jdbc.sql("""
                UPDATE policy_import
                   SET base_version_id=:base, base_change_no=:number, reviews=CAST(:reviews AS jsonb),
                       confirmed_by=:actor, confirmed_at=:now, confirmed_version_id=:version
                 WHERE tenant_id=:tenant AND source_revision=:revision AND confirmed_version_id IS NULL
                """)
                .param("base", command.base())
                .param("number", command.order())
                .param("reviews", json.writeValueAsString(command.reviews()))
                .param("actor", actor.userId())
                .param("now", now)
                .param("version", version.versionId())
                .param("tenant", id)
                .param("revision", command.revision())
                .update();
        if (updated != 1) throw POL_IMPORT_CONFLICT.failure();
        return IdempotentResponse.confirmed(
                200,
                ApiResponse.of(Map.of(
                        "sourceRevision",
                        command.revision(),
                        "versionId",
                        version.versionId(),
                        "changeNo",
                        next,
                        "effectiveAt",
                        now)));
    }
}
