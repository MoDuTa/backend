package com.moduta.policy.application.operating;

import static com.moduta.policy.application.operating.OperatingChange.KST;
import static com.moduta.policy.application.operatingquery.OperatingQueries.PRODUCTS_SQL;
import static com.moduta.policy.application.operatingquery.OperatingQueries.RULE_SQL;
import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.application.terms.AuditDeniedAccess;
import com.moduta.policy.config.NoticePeriods;
import com.moduta.policy.infra.client.TenantClient;
import com.moduta.policy.infra.client.TenantStatusCache;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-07·08 S1 정책과 상품의 공통 검토·저장. 외부 상태 확인 뒤 관할 잠금 안에서 기준 버전과 일정을 다시 확인한다. */
@Service
@lombok.RequiredArgsConstructor
class OperatingChanges {
    enum Type {
        POLICY("API-POL-12", "API-POL-13"),
        PRODUCTS("API-POL-14", "API-POL-15");
        final String review;
        final String save;

        Type(String review, String save) {
            this.review = review;
            this.save = save;
        }
    }

    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final TransactionTemplate transactions;
    private final JsonMapper json;
    private final IdempotentExecutor keys;
    private final BusinessNumbers numbers;
    private final OperatingLedger ledger;
    private final TenantClient tenant;
    private final AuditDeniedAccess denied;
    private final NoticePeriods noticePeriods;

    IdempotentResponse execute(
            Type type,
            CurrentUser actor,
            JsonNode request,
            @Nullable String requestedTenant,
            @Nullable IdempotencyKey key) {
        var scope = actor.tenantId();
        if (scope == null || scope.value().equals("000")) throw POL_FORBIDDEN.failure();
        String id = scope.value();
        String api = key == null ? type.review : type.save;
        if (requestedTenant != null) checkTenant(actor, api, id, requestedTenant);
        if (request.has("tenantId"))
            checkTenant(actor, api, id, request.path("tenantId").asString(""));
        if (key != null) {
            var replay = keys.find(type.save, key, Map.of("tenantId", id, "request", request));
            if (replay.isPresent()) return replay.get();
        }
        var command = OperatingChange.parse(request, type == Type.PRODUCTS);
        checkScope(actor, api, id, command);
        // 2.8의 단계마다 최신 상태를 한 번만 확인한다. 재전송된 성공 응답은 위에서 반환한다.
        String status = checkStatus(id);
        if (key == null) {
            return Objects.requireNonNull(transactions.execute(tx -> run(actor, id, command, status, false)));
        }
        // 멱등 키와 응답, 예약, 공지·감사·사본 이벤트를 공통 실행기의 한 트랜잭션에 넣는다.
        return keys.execute(
                type.save,
                key,
                Map.of("tenantId", id, "request", request),
                () -> run(actor, id, command, status, true));
    }

    private void checkTenant(CurrentUser actor, String api, String id, String requested) {
        if (!requested.matches("(?!000)[0-9]{3}")) throw POL_INVALID_INPUT.failure();
        if (!id.equals(requested)) {
            denied.execute(actor, api, "OUT_OF_SCOPE", null, null, requested);
            throw POL_FORBIDDEN.failure();
        }
    }

    private void checkScope(CurrentUser actor, String api, String id, OperatingChange command) {
        // 다른 관할의 원문과 조건을 읽지 않고 거절 감사에 필요한 소유자와 요청 번호만 확인한다.
        var reservations = new ArrayList<>(command.followUps().keySet());
        if (command.target() != null) reservations.add(command.target());
        if (reservations.isEmpty()) reservations.add("");
        record Outside(
                @Nullable String tenant,
                @Nullable String version,
                @Nullable String reservation) {}
        jdbc.sql("""
            SELECT tenant_id,version_id,NULL::varchar AS reservation_id FROM document_version
             WHERE version_id=:base AND tenant_id IS DISTINCT FROM :tenant
            UNION ALL
            SELECT tenant_id,NULL,reservation_id FROM reservation_scope
             WHERE reservation_id IN (:reservations) AND tenant_id IS DISTINCT FROM :tenant
            LIMIT 1
            """)
                .param("base", command.baseVersionId())
                .param("tenant", id)
                .param("reservations", reservations)
                .query((r, n) -> new Outside(r.getString(1), r.getString(2), r.getString(3)))
                .optional()
                .ifPresent(row -> {
                    denied.execute(actor, api, "OUT_OF_SCOPE", row.version(), row.reservation(), row.tenant());
                    throw POL_FORBIDDEN.failure();
                });
    }

    private String checkStatus(String id) {
        TenantClient.Status result;
        try {
            result = tenant.status(id).data();
        } catch (RemoteCallException e) {
            if (Integer.valueOf(404).equals(e.getStatus()) && e.hasCode("TNT_TENANT_NOT_FOUND"))
                throw POL_TENANT_NOT_SAVABLE.failure();
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        } catch (RuntimeException e) {
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        }
        if (result == null
                || !id.equals(result.tenantId())
                || result.operationStatus() == null
                || result.flags() == null) throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        try {
            if (!TenantStatusCache.consistent(
                    TenantStatus.valueOf(result.operationStatus()), result.flags(), result.ending()))
                throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        } catch (IllegalArgumentException unknownStatus) {
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        }
        if (!result.flags().path("isPolicySaveAllowed").asBoolean()) throw POL_TENANT_NOT_SAVABLE.failure();
        return result.operationStatus();
    }

    private IdempotentResponse run(CurrentUser actor, String id, OperatingChange command, String status, boolean save) {
        jdbc.sql("SELECT pg_advisory_xact_lock(24017,?)")
                .param(Integer.parseInt(id))
                .query()
                .singleRow();
        var ended = jdbc.sql(
                        "SELECT ended_at IS NOT NULL OR is_end_pending FROM tenant_snapshot WHERE tenant_id=? FOR SHARE")
                .param(id)
                .query(Boolean.class)
                .optional();
        if (ended.orElse(false)) throw POL_TENANT_NOT_SAVABLE.failure();
        var now = time.now().truncatedTo(ChronoUnit.MICROS).atOffset(KST);
        long last = jdbc.sql("SELECT coalesce(max(change_no),0) FROM policy_change WHERE tenant_id=?")
                .param(id)
                .query(Long.class)
                .single();
        if (last != command.baseChangeNo()) throw POL_BASE_CHANGED.failure();
        var versions = versions(id, now);
        if (versions.isEmpty()
                || versions.getFirst().effectiveAt().isAfter(now)
                || !versions.getFirst().versionId().equals(command.baseVersionId())) throw POL_BASE_CHANGED.failure();

        var schedule = new OperatingSchedule(
                command, now, numbers, status, noticePeriods.generalDays(), noticePeriods.adverseDays());
        var steps = schedule.calculate(versions.getFirst(), versions.subList(1, versions.size()));
        var conflicts = schedule.conflicts();
        if (save && !conflicts.isEmpty()) throw conflicts.getFirst().error().failure();
        Map<String, Long> orders = new HashMap<>();
        if (save) {
            // 1차로 교체·취소 대상의 시간대를 모두 비운다. 2차로 각 취소와 새 버전을 연속해서 기록한다.
            for (var step : steps) ledger.releaseSlot(id, step, now);
            for (var step : steps) {
                if (step.outcome().equals("KEPT")) continue;
                last += step.outcome().equals("REPLACED") ? 2 : 1;
                ledger.save(
                        actor,
                        command.productChange() ? Type.PRODUCTS.save : Type.POLICY.save,
                        id,
                        step.value(),
                        step.original(),
                        step.outcome(),
                        last,
                        now);
                orders.put(step.value().versionId(), last);
            }
        }
        var response = new LinkedHashMap<String, Object>();
        response.put("documentType", "LOCAL");
        response.put("tenantId", id);
        response.put("isImmediate", schedule.immediate());
        response.put("lastChangeNo", last);
        if (!save) {
            response.put("isSavable", conflicts.isEmpty());
            response.put("conflicts", conflicts);
        }
        response.put(
                "results",
                steps.stream()
                        .map(s -> result(s, orders.get(s.value().versionId())))
                        .toList());
        return IdempotentResponse.confirmed(200, ApiResponse.of(response));
    }

    private List<LocalVersion> versions(String id, OffsetDateTime now) {
        return jdbc.sql("""
            SELECT d.version_id,d.reservation_id,d.effective_at,d.change_kind,d.body,d.summary,d.direct_changes,
                %s AS rule, %s AS products
            FROM document_version d WHERE d.tenant_id=:tenant AND d.cancelled_at IS NULL AND (
              d.effective_at>:now OR d.version_id=(
                SELECT version_id FROM document_version WHERE tenant_id=:tenant AND cancelled_at IS NULL
                AND effective_at<=:now ORDER BY effective_at DESC,change_no DESC LIMIT 1))
            ORDER BY d.effective_at,d.change_no
            """.formatted(RULE_SQL, PRODUCTS_SQL))
                .param("tenant", id)
                .param("now", now)
                .query((r, n) -> {
                    var at = r.getObject("effective_at", OffsetDateTime.class).withOffsetSameInstant(KST);
                    String changes = r.getString("direct_changes");
                    var direct = changes == null ? json.createObjectNode() : json.readTree(changes);
                    var items = direct.isArray() ? direct : direct.path("directChangeItems");
                    if (at.isAfter(now) && (items.isMissingNode() || r.getString("reservation_id") == null))
                        throw POL_SNAPSHOT_UNAVAILABLE.failure();
                    if (r.getString("rule") == null) throw POL_SNAPSHOT_UNAVAILABLE.failure();
                    List<String> groups = items.isMissingNode() ? List.of() : OperatingChange.items(items, true);
                    return new LocalVersion(
                            r.getString("version_id"),
                            r.getString("reservation_id"),
                            at,
                            r.getString("change_kind"),
                            r.getString("body"),
                            r.getString("summary"),
                            groups,
                            OperatingChange.months(direct.path("directChangeMonths")),
                            OperatingChange.storedFields(direct.path("directChangeFields"), groups),
                            direct.path("directProductFields") instanceof ObjectNode fields
                                    ? fields
                                    : json.createObjectNode(),
                            (ObjectNode) json.readTree(r.getString("rule")),
                            (ArrayNode) json.readTree(r.getString("products")));
                })
                .list();
    }

    private static Map<String, @Nullable Object> result(OperatingSchedule.Step step, @Nullable Long number) {
        var result = new LinkedHashMap<String, @Nullable Object>();
        var v = step.value();
        var old = step.original();
        boolean cancelled = step.outcome().equals("CANCELLED");
        boolean kept = step.outcome().equals("KEPT");
        boolean preview = number == null && !kept;
        result.put("reservationId", preview && old == null ? null : v.reservationId());
        result.put("versionId", preview && !cancelled && !step.outcome().equals("RECALCULATED") ? null : v.versionId());
        result.put("previousVersionId", old == null || cancelled || kept ? null : old.versionId());
        result.put("outcome", step.outcome());
        result.put("status", cancelled ? "CANCELLED" : v.reservationId() == null ? "ACTIVE" : "PLANNED");
        result.put("effectiveAt", v.effectiveAt());
        result.put("changeKind", v.changeKind());
        result.put("changeNo", number);
        result.put("noticeAction", step.notice());
        result.put("isRenotice", "REPLACE".equals(step.notice()));
        result.put("minEffectiveAt", step.minimum());
        result.put("needsConfirmation", step.confirmation());
        result.put("changedItems", step.changed());
        result.put("body", v.body());
        result.put("summary", v.summary());
        result.put("directChangeFields", v.directChangeFields());
        result.put("rule", v.rule());
        result.put("products", v.products());
        return result;
    }
}
