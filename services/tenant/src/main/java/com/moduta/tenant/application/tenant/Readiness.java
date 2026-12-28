package com.moduta.tenant.application.tenant;

import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.tenant.infra.client.ReadinessClients.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

/** F-TNT-03 활성화·재개 요청 / F-TNT-04 요청 처리 / F-TNT-09 목록·상세. S1은 조회 결과를 저장하지 않는다. */
@Component
@RequiredArgsConstructor
public class Readiness {
    private final Policy policy;
    private final Station station;
    private final Drivers drivers;
    private final Integration integration;
    private final Clock clock;

    public record Item(
            String itemCode,
            String result,
            @Nullable Integer measuredCount,
            @Nullable String reasonCode,
            String source,
            String nextAction) {
        boolean passed() {
            return result.equals("MET") || result.equals("NOT_APPLICABLE");
        }
    }

    public record Check(
            boolean isPassed,
            String requestType,
            OffsetDateTime checkedAt,
            @Nullable Boolean isMigrationTarget,
            List<Item> items) {}

    public record Evidence(
            String migrationCheck,
            @Nullable Long policySourceRevision,
            @Nullable String importVersionId) {}

    record Evaluation(
            Check check, Evidence evidence, @Nullable String migrationReason) {
        int measured(String name) {
            return check.items.stream()
                    .filter(item -> item.itemCode.equals(name))
                    .mapToInt(item -> Objects.requireNonNull(item.measuredCount))
                    .findFirst()
                    .orElseThrow();
        }
    }

    Evaluation evaluate(String id, String type, @Nullable Evidence submitted) {
        boolean resume = type.equals("RESUME");
        var policies = fetch(() -> policy.current(id));
        var stations = fetch(() -> station.counts(id));
        var accounts = fetch(() -> drivers.count(id));
        var transfers = resume
                ? CompletableFuture.completedFuture((JsonNode) MissingNode.getInstance())
                : fetch(() -> integration.current(id));
        var p = central(id, policies.join(), "checkedAt");
        var s = stations.join();
        var d = central(id, accounts.join(), "countedAt");
        var migration = transfers.join();
        var step = code(migration, "reason");
        var migrationItem = migration(migration, step, submitted == null);
        Boolean target = (resume || migrationItem.result.equals("UNKNOWN"))
                ? null
                : !migrationItem.result.equals("NOT_APPLICABLE");
        var items = new ArrayList<Item>();
        var rev = p.path("sourceRevision");
        var version = code(p, "confirmedVersionId");
        var proof = new Evidence(
                resume ? "SKIPPED" : Boolean.FALSE.equals(target) ? "NOT_TARGET" : "PASS",
                Boolean.TRUE.equals(target) && rev.isIntegralNumber() && rev.canConvertToLong() ? rev.asLong() : null,
                Boolean.TRUE.equals(target) ? version : null);
        items.add(policyItem(p, resume, target, proof, submitted));
        items.add(count("PASS_PRODUCT", "policy", number(p, "sellingProductCount"), 20, "PASS_COUNT_OUT_OF_RANGE"));
        var total = number(s, "operatingStationCount");
        var available = number(s, "availableStationCount");
        items.add(count("STATION", "station", total, Integer.MAX_VALUE, "NO_BEACON_STATION"));
        items.add(count(
                "BIKE",
                "station",
                total != null && available != null && available > total ? null : available,
                Integer.MAX_VALUE,
                "NO_RENTABLE_STATION"));
        items.add(count("DRIVER", "account", number(d, "activeDriverCount"), Integer.MAX_VALUE, "NO_ACTIVE_DRIVER"));
        if (!resume) items.add(migrationItem);
        return new Evaluation(
                new Check(
                        items.stream().allMatch(Item::passed),
                        type,
                        clock.instant().atOffset(ZoneOffset.ofHours(9)),
                        target,
                        items),
                proof,
                step);
    }

    // 네 응답의 제한 시간을 동시에 시작한다. 공통 클라이언트가 원 요청 번호로 내부 헤더를 만든다.
    private CompletableFuture<JsonNode> fetch(Supplier<ApiResponse<JsonNode>> call) {
        String trace = LogContext.requestId();
        return CompletableFuture.<JsonNode>supplyAsync(
                        () -> {
                            LogContext.put(LogContext.REQUEST_ID, trace);
                            try {
                                var response = call.get();
                                return response == null || response.data() == null
                                        ? MissingNode.getInstance()
                                        : response.data();
                            } finally {
                                LogContext.clear();
                            }
                        },
                        runnable -> Thread.startVirtualThread(runnable))
                .completeOnTimeout(MissingNode.getInstance(), 5, TimeUnit.SECONDS)
                .exceptionally(error -> MissingNode.getInstance());
    }

    private static JsonNode central(String id, JsonNode data, String timestamp) {
        if (!id.equals(code(data, "tenantId"))) return MissingNode.getInstance();
        try {
            Instant.parse(data.path(timestamp).asString(""));
            return data;
        } catch (java.time.format.DateTimeParseException invalid) {
            return MissingNode.getInstance();
        }
    }

    private static @Nullable String code(JsonNode data, String key) {
        var node = data.path(key);
        return node.isString() && !node.asString().isBlank() ? node.asString() : null;
    }

    private static @Nullable Integer number(JsonNode data, String key) {
        var node = data.path(key);
        return node.isIntegralNumber() && node.canConvertToInt() && node.asInt() >= 0 ? node.asInt() : null;
    }

    private static Item item(
            String name, String source, String result, @Nullable Integer value, @Nullable String reason) {
        return new Item(
                name,
                result,
                value,
                reason,
                source,
                switch (result) {
                    case "UNKNOWN" -> "CHECK_LINK_AND_RECHECK";
                    case "NOT_MET" -> "PREPARE_AND_RECHECK";
                    default -> "NONE";
                });
    }

    private static Item count(String name, String source, @Nullable Integer value, int max, @Nullable String reason) {
        if (value == null) return item(name, source, "UNKNOWN", null, "NO_RESPONSE");
        boolean met = value > 0 && value <= max;
        return item(name, source, met ? "MET" : "NOT_MET", value, met ? null : reason);
    }

    private static Item migration(JsonNode data, @Nullable String reason, boolean submission) {
        String name = "MIGRATION_READY";
        String status = code(data, "status");
        if ("READY".equals(status) && "ALL_VERIFIED".equals(reason))
            return item(name, "integration", "MET", null, null);
        if ("NOT_APPLICABLE".equals(status) && "NO_LEGACY_SERVICE".equals(reason))
            return item(name, "integration", "NOT_APPLICABLE", null, reason);
        if (reason != null && ("CHECKING".equals(status) || "HELD".equals(status))) {
            boolean roster = submission && "CHECKING".equals(status) && reason.equals("ROSTER_ONLY");
            return item(name, "integration", roster ? "MET" : "NOT_MET", null, reason);
        }
        return item(name, "integration", "UNKNOWN", null, data.isMissingNode() ? "NO_RESPONSE" : "TARGET_UNKNOWN");
    }

    private static Item policyItem(
            JsonNode data, boolean resume, @Nullable Boolean target, Evidence proof, @Nullable Evidence submitted) {
        String name = "OPERATION_POLICY";
        var unknown = item(name, "policy", "UNKNOWN", null, data.isMissingNode() ? "NO_RESPONSE" : "IMPORT_UNKNOWN");
        var current = data.path("hasCurrentPolicy");
        if (!current.isBoolean() || (!resume && target == null)) return unknown;
        if (!current.asBoolean())
            return data.path("currentVersionId").isNull()
                    ? item(name, "policy", "NOT_MET", 0, "NO_ACTIVE_POLICY")
                    : unknown;
        var currentVersion = code(data, "currentVersionId");
        if (currentVersion == null || !currentVersion.matches(ActivationRequests.UUID_V7)) return unknown;
        if (Boolean.TRUE.equals(target)) {
            String state = code(data, "importStatus");
            if ("MISSING".equals(state)
                    && data.path("sourceRevision").isNull()
                    && data.path("confirmedVersionId").isNull())
                return item(name, "policy", "NOT_MET", 1, "IMPORT_MISSING");
            Long revision = proof.policySourceRevision;
            if (revision == null || revision < 1 || revision > 9_007_199_254_740_991L) return unknown;
            if ("PENDING".equals(state) && data.path("confirmedVersionId").isNull())
                return item(name, "policy", "NOT_MET", 1, "IMPORT_PENDING");
            if (!"CONFIRMED".equals(state)
                    || proof.importVersionId == null
                    || !proof.importVersionId.matches(ActivationRequests.UUID_V7)) return unknown;
            if (submitted != null
                    && submitted.policySourceRevision != null
                    && (revision < submitted.policySourceRevision
                            || (revision.equals(submitted.policySourceRevision)
                                    && !proof.importVersionId.equals(submitted.importVersionId)))) return unknown;
        }
        return item(name, "policy", "MET", 1, null);
    }
}
