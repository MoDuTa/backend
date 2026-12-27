package com.moduta.policy.application.operating;

import static com.moduta.policy.domain.PolicyError.POL_INVALID_INPUT;
import static com.moduta.policy.domain.PolicyError.POL_SNAPSHOT_UNAVAILABLE;

import com.moduta.policy.domain.MonthlyOperatingHours;
import com.moduta.policy.domain.PolicyIds;
import java.time.*;
import java.util.*;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-07·08 변경안. 변경 전 값은 요청에서 신뢰하지 않고 저장된 정책에서 읽는다. */
record OperatingChange(
        String action,
        String baseVersionId,
        long baseChangeNo,
        @Nullable String target,
        @Nullable OffsetDateTime effectiveAt,
        String kind,
        String body,
        String summary,
        List<String> items,
        List<Integer> months,
        ObjectNode rule,
        @Nullable ArrayNode products,
        Map<String, FollowUp> followUps) {

    static final ZoneOffset KST = ZoneOffset.ofHours(9);
    static final List<String> FARE_FIELDS = List.of("chargeUnitMinutes", "unitFee", "graceMinutes");
    static final Map<String, List<String>> GROUPS = Map.of(
            "FARE",
            FARE_FIELDS,
            "FEE_CAP",
            List.of("feeCap"),
            "THEFT_HOURS",
            List.of("theftHours"),
            "LOSS_HOURS",
            List.of("lossHours"),
            "REFUND",
            List.of("refundDays", "refundType"));
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    record FollowUp(
            @Nullable String body,
            @Nullable String summary,
            @Nullable String kind,
            @Nullable OffsetDateTime at) {}

    boolean productChange() {
        return products != null;
    }

    static OperatingChange parse(JsonNode input, boolean products) {
        String action = required(input, "action");
        require(Set.of("REGISTER", "ADD", "REPLACE", "CANCEL").contains(action));
        String base = required(input, "baseVersionId");
        PolicyIds.requireValid(base);
        var order = input.path("baseChangeNo");
        require(order.isIntegralNumber()
                && order.canConvertToLong()
                && order.asLong() > 0
                && order.asLong() <= 9007199254740991L);
        String target = optional(input, "targetReservationId");
        require(action.equals("REGISTER") == (target == null));
        if (target != null) PolicyIds.requireValid(target);
        var next = new LinkedHashMap<String, FollowUp>();
        if (input.has("followUps")) {
            require(input.path("followUps").isArray());
            for (var row : input.path("followUps")) {
                var follow = new FollowUp(optional(row, "body"), optional(row, "summary"), kind(row), time(row));
                String reservation = required(row, "reservationId");
                PolicyIds.requireValid(reservation);
                require(next.put(reservation, follow) == null);
            }
        }
        var at = time(input);
        var kind = kind(input);
        if (action.equals("CANCEL")) {
            require(at == null);
            return new OperatingChange(
                    action,
                    base,
                    order.asLong(),
                    target,
                    null,
                    "GENERAL",
                    "",
                    "",
                    List.of(),
                    List.of(),
                    NODES.objectNode(),
                    products ? NODES.arrayNode() : null,
                    next);
        }
        require(at == null || kind != null);
        if (products) {
            var body = optional(input, "body");
            var summary = optional(input, "summary");
            require(at == null || (body != null && summary != null));
            return new OperatingChange(
                    action,
                    base,
                    order.asLong(),
                    target,
                    at,
                    kind == null ? "GENERAL" : kind,
                    Objects.requireNonNullElse(body, ""),
                    Objects.requireNonNullElse(summary, ""),
                    List.of("PRODUCTS"),
                    List.of(),
                    NODES.objectNode(),
                    ProductChanges.parse(input.path("products")),
                    next);
        }
        var items = items(input.path("directChangeItems"), false);
        require(!items.isEmpty() || action.equals("REPLACE"));
        var months = months(input.path("directChangeMonths"));
        boolean changesHours = items.contains(MonthlyOperatingHours.ITEM);
        require(changesHours == !months.isEmpty());
        ObjectNode rule = validateRule(input.path("rule"), changesHours);
        return new OperatingChange(
                action,
                base,
                order.asLong(),
                target,
                at,
                kind == null ? "GENERAL" : kind,
                required(input, "body"),
                required(input, "summary"),
                items,
                months,
                rule,
                null,
                next);
    }

    static List<String> items(JsonNode input, boolean stored) {
        require(input.isArray());
        var result = new LinkedHashSet<String>();
        for (var item : input) {
            String code = item.asString("");
            require((GROUPS.containsKey(code)
                            || MonthlyOperatingHours.ITEM.equals(code)
                            || (stored && code.equals("PRODUCTS")))
                    && result.add(code));
        }
        return List.copyOf(result);
    }

    static List<String> storedFields(JsonNode input, List<String> items) {
        if (input.isMissingNode()) return List.of();
        if (!input.isArray()) throw POL_SNAPSHOT_UNAVAILABLE.failure();
        var fields = new LinkedHashSet<String>();
        for (var value : input) {
            String field = value.asString("");
            if (!fields.add(field)
                    || items.stream()
                            .noneMatch(group ->
                                    GROUPS.getOrDefault(group, List.of()).contains(field)))
                throw POL_SNAPSHOT_UNAVAILABLE.failure();
        }
        return List.copyOf(fields);
    }

    static List<Integer> months(JsonNode input) {
        if (input.isMissingNode()) return List.of();
        require(input.isArray() && input.size() <= 12);
        var result = new TreeSet<Integer>();
        for (var month : input) require(result.add(MonthlyOperatingHours.month(month)));
        return List.copyOf(result);
    }

    private static ObjectNode validateRule(JsonNode submitted, boolean changesHours) {
        require(submitted.isObject());
        var rule = NODES.objectNode();
        integer(submitted, rule, "chargeUnitMinutes", 1, false);
        integer(submitted, rule, "unitFee", 0, false);
        integer(submitted, rule, "graceMinutes", 0, false);
        integer(submitted, rule, "feeCap", 0, true);
        integer(submitted, rule, "theftHours", 1, false);
        integer(submitted, rule, "lossHours", 1, false);
        require(rule.path("lossHours").asInt() <= 72);
        integer(submitted, rule, "refundDays", 0, true);
        var refund = optional(submitted, "refundType");
        require(rule.path("refundDays").isNull() == (refund == null)
                && (refund == null || Set.of("NONE", "PRORATED").contains(refund)));
        rule.put("refundType", refund);
        if (submitted.has(MonthlyOperatingHours.FIELD)) {
            rule.set(
                    MonthlyOperatingHours.FIELD,
                    MonthlyOperatingHours.normalize(submitted.path(MonthlyOperatingHours.FIELD)));
        } else require(!changesHours);
        return rule;
    }

    static void integer(JsonNode source, ObjectNode target, String key, int minimum, boolean nullable) {
        var value = source.path(key);
        if (nullable && (value.isMissingNode() || value.isNull())) {
            target.putNull(key);
            return;
        }
        require(value.isIntegralNumber() && value.canConvertToInt() && value.asInt() >= minimum);
        target.put(key, value.asInt());
    }

    static String required(JsonNode row, String field) {
        var value = optional(row, field);
        if (value == null) throw POL_INVALID_INPUT.failure();
        return value;
    }

    private static @Nullable String optional(JsonNode row, String field) {
        var value = row.path(field);
        if (value.isNull() || value.isMissingNode()) return null;
        require(value.isString()
                && !value.asString().isBlank()
                && value.asString().indexOf(0) < 0);
        return value.asString();
    }

    private static @Nullable String kind(JsonNode row) {
        String kind = optional(row, "changeKind");
        require(kind == null || Set.of("GENERAL", "ADVERSE").contains(kind));
        return kind;
    }

    private static @Nullable OffsetDateTime time(JsonNode row) {
        var time = optional(row, "effectiveAt");
        if (time == null) return null;
        try {
            var result = OffsetDateTime.parse(time).withOffsetSameInstant(KST);
            require(result.getNano() % 1000 == 0);
            return result;
        } catch (DateTimeException e) {
            throw POL_INVALID_INPUT.failure();
        }
    }

    static void require(boolean valid) {
        if (!valid) throw POL_INVALID_INPUT.failure();
    }
}
