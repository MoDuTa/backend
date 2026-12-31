package com.moduta.policy.application.operating;

import static com.moduta.policy.application.operating.OperatingChange.*;
import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.policy.domain.MonthlyOperatingHours;
import com.moduta.policy.domain.PolicyIds;
import java.time.OffsetDateTime;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-17 R-POL-07 관리자가 제출한 정책·상품 전체와 항목별 근거 */
record ImportConfirmation(
        long revision,
        String base,
        long order,
        String body,
        String summary,
        ObjectNode rule,
        ArrayNode products,
        ArrayNode reviews) {

    static ImportConfirmation parse(JsonNode input) {
        long revision = number(input.path("sourceRevision"));
        String base = required(input, "baseVersionId");
        PolicyIds.requireValid(base);
        long order = number(input.path("baseChangeNo"));
        try {
            var supplied = input.path("rule");
            var rule = validateRule(supplied, true);
            require(rule.propertyNames().containsAll(supplied.propertyNames()));
            require(!rule.path("refundDays").isNull() && OperatingSchedule.fareFits(rule));
            var products = ProductChanges.parse(input.path("products"));
            require(!ProductChanges.duplicate(products));
            int selling = 0;
            for (var product : products)
                if ("SELLING".equals(product.path("saleStatus").asString())) selling++;
            require(selling >= 1 && selling <= 20);
            var reviews = input.path("reviews");
            require(reviews.isArray());
            var keys = new HashSet<String>();
            for (var row : reviews) {
                var key = required(row, "key");
                var action = required(row, "action");
                required(row, "reason");
                require(row.size() == 3 && keys.add(key));
                require(
                        ImportReviews.MANDATORY.contains(key)
                                ? Set.of("CONFIRM", "ADJUST").contains(action)
                                : Set.of("ADJUST", "EXCLUDE").contains(action));
            }
            return new ImportConfirmation(
                    revision,
                    base,
                    order,
                    required(input, "body"),
                    required(input, "summary"),
                    rule,
                    products,
                    (ArrayNode) reviews);
        } catch (BusinessException e) {
            if (e.getErrorCode() != POL_INVALID_INPUT) throw e;
            throw POL_IMPORT_INCOMPLETE.failure();
        }
    }

    private static long number(JsonNode value) {
        require(value.isIntegralNumber()
                && value.canConvertToLong()
                && value.asLong() >= 1
                && value.asLong() <= 9007199254740991L);
        return value.asLong();
    }

    void check(ImportReviews.Latest latest) {
        if (latest.revision() != revision || latest.confirmedVersion() != null) throw POL_IMPORT_CONFLICT.failure();
        if (!base.equals(latest.version()) || latest.changeNo() != order || order == 9007199254740991L)
            throw POL_BASE_CHANGED.failure();
        if (!latest.ready()) throw POL_TENANT_NOT_SAVABLE.failure();
        var remaining = new HashSet<>(latest.reviewKeys());
        for (var row : reviews)
            if (!remaining.remove(row.path("key").asString())) throw POL_IMPORT_INCOMPLETE.failure();
        if (!remaining.isEmpty() || !ProductChanges.validSubmission(latest.products(), products))
            throw POL_IMPORT_INCOMPLETE.failure();
    }

    LocalVersion version(String id, OffsetDateTime now, ImportReviews.Latest latest) {
        var items = new ArrayList<String>();
        var fields = new ArrayList<String>();
        for (var group : List.of("FARE", "FEE_CAP", "THEFT_HOURS", "LOSS_HOURS", "REFUND")) {
            for (var field : GROUPS.getOrDefault(group, List.of())) {
                if (latest.rule().path(field).equals(rule.path(field))) continue;
                if (!items.contains(group)) items.add(group);
                fields.add(field);
            }
        }
        var months = MonthlyOperatingHours.changedMonths(
                latest.rule().path(MonthlyOperatingHours.FIELD), rule.path(MonthlyOperatingHours.FIELD));
        if (!months.isEmpty()) items.add(MonthlyOperatingHours.ITEM);
        var productFields = ProductChanges.fields(latest.products(), products);
        if (!productFields.isEmpty()) items.add("PRODUCTS");
        return new LocalVersion(
                id, null, now, "GENERAL", body, summary, items, months, fields, productFields, rule, products);
    }
}
