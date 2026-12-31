package com.moduta.policy.application.operating;

import static com.moduta.policy.application.operating.OperatingChange.*;
import static com.moduta.policy.domain.PolicyError.POL_TENANT_MISMATCH;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.policy.domain.MonthlyOperatingHours;
import java.util.*;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-18 기존 정책 초안 접수. 누락된 후보와 명시한 null·빈 배열을 구별한다. */
record PolicyImport(String tenantId, long readyAppliedNo, long sourceRevision, String sources) {
    private static final Set<String> RESERVED = Set.of("REFUND", "THEFT", "LOSS");
    private static final Set<String> RULE_FIELDS = Set.of(
            "chargeUnitMinutes",
            "unitFee",
            "graceMinutes",
            "feeCap",
            "theftHours",
            "lossHours",
            "refundDays",
            "refundType",
            MonthlyOperatingHours.FIELD);
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private record Origin(String org, String system) {}

    static PolicyImport parse(JsonNode body, @Nullable TenantId caller, ObjectWriter writer) {
        String id = required(body, "tenantId");
        require(id.matches("(?!000)[0-9]{3}"));
        if (caller == null || !caller.value().equals(id)) throw POL_TENANT_MISMATCH.failure();
        long applied = number(body.path("readyAppliedNo"));
        long revision = number(body.path("sourceRevision"));
        var sources = body.path("sources");
        require(body.size() == 4 && sources.isArray() && !sources.isEmpty());

        var sorted = new TreeMap<Origin, ObjectNode>(
                Comparator.comparing(Origin::org).thenComparing(Origin::system));
        var keys = new HashSet<String>();
        for (var source : sources) {
            var origin = new Origin(identifier(source, "legacyOrgId"), identifier(source, "sourceSystemId"));
            identifier(source, "sourceRef");
            require(source.size() == 7);
            if (!source.path("referenceText").isNull()) required(source, "referenceText");
            var issues = source.path("issues");
            require(issues.isArray());
            var byKey = new TreeMap<String, JsonNode>();
            for (var issue : issues) {
                String key = required(issue, "issueKey");
                require(issue.size() == 2 && !RESERVED.contains(key) && keys.add(key));
                required(issue, "reason");
                byKey.put(key, issue);
            }
            var row = ((ObjectNode) source).deepCopy();
            row.set("issues", NODES.arrayNode().addAll(byKey.values()));
            row.set("rule", rule(source.path("rule"), !issues.isEmpty()));
            var products = ProductChanges.parse(source.path("products"));
            require(!ProductChanges.duplicate(products));
            row.set("products", products);
            require(sorted.put(origin, row) == null);
        }
        checkConflicts(sorted.values());
        return new PolicyImport(id, applied, revision, writer.writeValueAsString(sorted.values()));
    }

    // 어느 쪽에도 확인 사항이 없으면 공통 운영 조건과 같은 코드의 상품은 일치해야 한다.
    private static void checkConflicts(Collection<ObjectNode> sources) {
        JsonNode rule = null;
        var products = new HashMap<String, JsonNode>();
        for (var source : sources) {
            if (!source.path("issues").isEmpty()) continue;
            var candidate = source.path("rule");
            require(rule == null || rule.equals(candidate));
            rule = candidate;
            for (var product : source.path("products")) {
                var previous = products.putIfAbsent(product.path("productCode").asString(), product);
                require(previous == null || previous.equals(product));
            }
        }
    }

    private static String identifier(JsonNode source, String field) {
        String value = required(source, field);
        require(value.length() <= 40);
        return value;
    }

    private static long number(JsonNode value) {
        require(value.isIntegralNumber()
                && value.canConvertToLong()
                && value.asLong() > 0
                && value.asLong() <= 9007199254740991L);
        return value.asLong();
    }

    // 변환할 수 없는 항목은 사유와 함께 생략한다. 확정 때 필요한 값을 임의로 채우지 않는다.
    private static ObjectNode rule(JsonNode rule, boolean hasReason) {
        require(rule.isObject() && RULE_FIELDS.containsAll(rule.propertyNames()));
        require(hasReason || rule.size() == RULE_FIELDS.size());
        var result = NODES.objectNode();
        for (String field : rule.propertyNames()) {
            switch (field) {
                case MonthlyOperatingHours.FIELD ->
                    result.set(field, MonthlyOperatingHours.normalize(rule.path(field)));
                case "refundType" -> {
                    var type = rule.path(field);
                    require(type.isNull()
                            || (type.isString() && Set.of("NONE", "PRORATED").contains(type.asString())));
                    result.set(field, type);
                }
                case "theftHours", "lossHours" -> {
                    integer(rule, result, field, 1, false);
                    if (field.equals("lossHours")) require(result.path(field).asInt() <= 72);
                }
                default -> integer(rule, result, field, field.equals("chargeUnitMinutes") ? 1 : 0, true);
            }
        }
        checkNulls(rule, FARE_FIELDS);
        checkNulls(rule, List.of("refundDays", "refundType"));
        return result;
    }

    private static void checkNulls(JsonNode rule, List<String> fields) {
        require(fields.stream()
                        .filter(rule::has)
                        .map(name -> rule.path(name).isNull())
                        .distinct()
                        .count()
                <= 1);
    }
}
