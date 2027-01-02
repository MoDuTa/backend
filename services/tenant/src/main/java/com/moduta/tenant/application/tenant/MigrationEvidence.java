package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.application.tenant.CleanupLog.Task.*;
import static com.moduta.tenant.application.tenant.CleanupQueries.*;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.tenant.application.port.CleanupPort;
import com.moduta.tenant.application.port.CleanupPort.End;
import java.time.*;
import java.util.*;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** F-TNT-12 정리 확인. API-ITG-10의 전량 목록과 API-ACC-77을 비교한다. 원문은 조회 중에만 사용한다. */
record MigrationEvidence(Map<Scope, Account> accounts, Map<Target, Pending> lists) {
    record Scope(String org, String migration) {
        static Scope of(JsonNode row) {
            return new Scope(id(row, "legacyOrgId"), id(row, "migrationRef"));
        }
    }

    record Account(JsonNode regional, JsonNode central, long unsent) {
        long latestVersion() {
            long latest = 0;
            for (var source : List.of(regional, central)) {
                var v = source.path("guidance").path("listVersion");
                if (v.isIntegralNumber() && v.canConvertToLong() && v.asLong() <= 9007199254740991L)
                    latest = Math.max(latest, v.asLong());
            }
            return latest;
        }
    }

    enum Operation {
        BILLING_SUCCESSION(
                "BILLING",
                "MIGRATION",
                "successionRequestId",
                "STORED",
                "WITHDRAWING",
                "REJECTED",
                "HELD",
                "NOT_FOUND"),
        PAYMENT_HISTORY("PAYMENT", "MIGRATION", "reflectRequestId", "SAVED", "NONE"),
        RENTAL_HISTORY("RENTAL", "MIGRATION", "reflectRequestId", "SAVED", "LINKED", "REJECTED", "NONE"),
        MILEAGE_MIGRATION("MILEAGE", "MIGRATION", "requestId", "STORED", "REJECTED", "PROCESSING", "NOT_FOUND"),
        MILEAGE_ADJUSTMENT(
                "MILEAGE", "ADJUSTMENT", "requestId", "APPLIED", "HELD", "REJECTED", "PROCESSING", "NOT_FOUND");

        final String service;
        final String work;
        final String field;

        @SuppressWarnings("ImmutableEnumChecker") // Set.of로만 만든 불변 코드 집합
        final Set<String> codes;

        Operation(String service, String work, String field, String... codes) {
            this.service = service;
            this.work = work;
            this.field = field;
            this.codes = Set.of(codes);
        }

        JsonNode results(CleanupPort port, String tenant, List<String> ids) {
            return switch (this) {
                case BILLING_SUCCESSION -> read(() -> port.successionResults(tenant, ids));
                case RENTAL_HISTORY ->
                    read(() -> port.rentalResults(tenant, ids)).path("items");
                case PAYMENT_HISTORY ->
                    read(() -> port.paymentResults(tenant, ids)).path("items");
                case MILEAGE_MIGRATION, MILEAGE_ADJUSTMENT -> {
                    var response = read(() -> port.mileageResults(tenant, work, ids));
                    require(work.equals(text(response, "requestType")));
                    yield response.path("results");
                }
            };
        }
    }

    record Target(Scope scope, Operation operation) {}

    record Pending(long version, List<String> ids, long unsent) {}

    record Result(String requestId, String result, String checkedAt) {}

    record Readback(
            String tenantId,
            long endAppliedNo,
            String legacyOrgId,
            String migrationRef,
            String service,
            String work,
            long listVersion,
            int totalCount,
            long tenantEndedUnsentCount,
            List<Result> results) {}

    static @Nullable MigrationEvidence load(CleanupPort port, End end, CleanupLog log) {
        var integration = start(() -> port.integration(end));
        var account = start(() -> port.account(end));
        var regional = log.attempt(INTEGRATION, () -> await(integration));
        var right = log.attempt(ACCOUNT, () -> scopes(end, await(account)));
        if (regional == null) return null;
        var left = log.attempt(INTEGRATION, () -> scopes(end, regional));
        if (left == null || right == null) return null;
        if (!left.keySet().equals(right.keySet())) {
            log.report(ACCOUNT_PROOF, CleanupLog.Reason.MISMATCH);
            return null;
        }
        return log.attempt(MIGRATION_LIST, () -> assemble(regional, left, right));
    }

    private static MigrationEvidence assemble(
            JsonNode regional, Map<Scope, JsonNode> left, Map<Scope, JsonNode> right) {
        Map<Scope, Account> accounts = new LinkedHashMap<>();
        left.forEach((scope, row) -> accounts.put(
                scope,
                new Account(row, Objects.requireNonNull(right.get(scope)), count(row, "tenantEndedUnsentCount"))));
        var pending = regional.path("pendingLists");
        require(pending.isArray() && pending.size() == accounts.size() * Operation.values().length);
        Map<Target, Pending> lists = new LinkedHashMap<>();
        Map<Operation, Set<String>> seen = new EnumMap<>(Operation.class);
        for (var list : pending) {
            var scope = Scope.of(list);
            var source = accounts.get(scope);
            if (source == null) throw new Rejected(CleanupLog.Reason.MISMATCH);
            Operation op;
            try {
                op = Operation.valueOf(text(list, "operation"));
            } catch (IllegalArgumentException invalid) {
                throw new Rejected(CleanupLog.Reason.INVALID_RESPONSE);
            }
            var target = new Target(scope, op);
            var version = number(list, "listVersion");
            var array = list.path("requestIds");
            require(version > 0 && array.isArray() && array.size() == count(list, "totalCount"));
            List<String> ids = new ArrayList<>();
            for (var value : array) {
                require(value.isString());
                String id = value.asString();
                require(!id.isBlank()
                        && id.length() <= 40
                        && seen.computeIfAbsent(op, k -> new HashSet<>()).add(id));
                if (op == Operation.BILLING_SUCCESSION) {
                    UUID uuid;
                    try {
                        uuid = UUID.fromString(id);
                    } catch (IllegalArgumentException invalid) {
                        throw new Rejected(CleanupLog.Reason.INVALID_RESPONSE);
                    }
                    require(uuid.version() == 7
                            && uuid.variant() == 2
                            && uuid.toString().equals(id));
                }
                ids.add(id);
            }
            ids.sort(String::compareTo);
            require(lists.put(target, new Pending(version, List.copyOf(ids), source.unsent())) == null);
        }
        return new MigrationEvidence(accounts, lists);
    }

    private static Map<Scope, JsonNode> scopes(End end, JsonNode data) {
        require(text(data, "tenantId").equals(end.tenantId()) && number(data, "endAppliedNo") == end.endAppliedNo());
        var scopes = data.path("scopes");
        require(scopes.isArray());
        Map<Scope, JsonNode> result = new LinkedHashMap<>();
        for (var scope : scopes) {
            require(scope instanceof ObjectNode);
            var normalized = ((ObjectNode) scope).deepCopy();
            var items = scope.path("items");
            if (items.isArray()) {
                var ordered = normalized.putArray("items");
                items.valueStream()
                        .sorted(Comparator.comparing(item -> text(item, "accountRequestId")))
                        .forEach(ordered::add);
            }
            require(result.put(Scope.of(scope), normalized) == null);
        }
        return result;
    }

    static long count(JsonNode row, String field) {
        String value = text(row, field);
        require(value.matches("0|[1-9][0-9]{0,18}"));
        return Long.parseLong(value);
    }

    private static String id(JsonNode row, String field) {
        String id = text(row, field);
        require(id.length() <= 40 && id.indexOf(0) < 0);
        return id;
    }

    static void validateItems(Account account) {
        for (var item : account.regional().path("items")) OffsetDateTime.parse(text(item, "lookupVerifiedAt"));
        for (var source : List.of(account.regional(), account.central())) {
            var items = source.path("items");
            require(items.isArray() && items.size() == count(source, "totalCount"));
            for (var item : items) {
                id(item, "accountRequestId");
                OffsetDateTime.parse(text(item, "receivedAt"));
            }
        }
    }

    static Readback query(CleanupPort port, DatabaseTime clock, End end, Target target, Pending pending) {
        var op = target.operation();
        var ids = pending.ids();
        List<Result> results = new ArrayList<>();
        // API-ITG-10과 Tenant 3.5의 분할 제안. 원본 요청이나 응답 상세는 남기지 않는다.
        for (int from = 0; from < ids.size(); from += 100) {
            var batch = ids.subList(from, Math.min(ids.size(), from + 100));
            var rows = op.results(port, end.tenantId(), batch);
            require(rows.isArray() && rows.size() == batch.size());
            String at = clock.now().toString();
            var remaining = new HashSet<>(batch);
            for (var row : rows) {
                var id = id(row, op.field);
                var code = text(row, op.service.equals("MILEAGE") ? "result" : "outcome");
                require(remaining.remove(id) && op.codes.contains(code));
                results.add(new Result(id, code, at));
            }
        }
        return new Readback(
                end.tenantId(),
                end.endAppliedNo(),
                target.scope().org(),
                target.scope().migration(),
                op.service,
                op.work,
                pending.version(),
                ids.size(),
                pending.unsent(),
                results);
    }
}
