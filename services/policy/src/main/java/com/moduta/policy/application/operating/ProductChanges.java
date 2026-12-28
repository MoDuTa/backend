package com.moduta.policy.application.operating;

import static com.moduta.policy.application.operating.OperatingChange.*;

import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-08 이용권 상품 일괄 변경과 F-POL-07 S1의 상품별 직접 변경 계산. */
record ProductChanges(ArrayNode products, boolean noticeChanged, boolean conflict) {
    private static final List<String> FIELDS =
            List.of("productName", "productType", "price", "rideMinutes", "validityDays", "saleStatus");

    static ArrayNode parse(JsonNode input) {
        require(input.isArray());
        var rows = new ArrayList<ObjectNode>();
        for (var row : input) {
            require(row.isObject() && row.size() == FIELDS.size() + 1);
            var code = required(row, "productCode");
            var name = required(row, "productName");
            var type = required(row, "productType");
            var status = required(row, "saleStatus");
            require(code.length() <= 40
                    && name.length() <= 100
                    && type.matches("[A-Z][A-Z0-9_]{0,63}")
                    && Set.of("SELLING", "STOPPED").contains(status));
            var product = ((ObjectNode) row).deepCopy();
            integer(row, product, "price", 0, false);
            integer(row, product, "rideMinutes", 1, false);
            integer(row, product, "validityDays", 1, false);
            rows.add(product);
        }
        rows.sort(Comparator.comparing(row -> row.path("productCode").asString()));
        return ((ArrayNode) input).arrayNode().addAll(rows);
    }

    private static Map<String, ObjectNode> byCode(ArrayNode rows) {
        var result = new TreeMap<String, ObjectNode>();
        for (var row : rows) result.put(row.path("productCode").asString(), (ObjectNode) row);
        return result;
    }

    static boolean duplicate(ArrayNode rows) {
        return byCode(rows).size() != rows.size();
    }

    static boolean additionsAndStopsOnly(ArrayNode current, ArrayNode submitted) {
        var existing = byCode(current);
        for (var row : submitted) {
            var old = existing.get(row.path("productCode").asString());
            if (old == null || old.equals(row)) continue;
            if (!stopped(row) || !old.deepCopy().put("saleStatus", "STOPPED").equals(row)) return false;
        }
        return true;
    }

    private static boolean stopped(JsonNode row) {
        return "STOPPED".equals(row.path("saleStatus").asString());
    }

    // 앞 예약의 값이 나중에 같은 값으로 바뀌어도 이 예약에서 직접 정한 항목을 잃지 않는다.
    static ObjectNode fields(ArrayNode before, ArrayNode after) {
        var base = byCode(before);
        var fields = after.objectNode();
        for (var row : after) {
            var code = row.path("productCode").asString();
            var old = base.get(code);
            if (row.equals(old)) continue;
            var names = fields.putArray(code);
            if (old == null) names.add("productCode");
            for (var field : FIELDS) if (old == null || !old.path(field).equals(row.path(field))) names.add(field);
        }
        return fields;
    }

    static boolean validSubmission(ArrayNode before, ArrayNode after) {
        var next = byCode(after);
        for (var old : before) {
            var row = next.get(old.path("productCode").asString());
            if (row == null || (stopped(row) && !old.path("price").equals(row.path("price")))) return false;
        }
        return true;
    }

    static boolean preserves(LocalVersion target, ArrayNode submitted) {
        var next = byCode(submitted);
        for (var product : target.products()) {
            var code = product.path("productCode").asString();
            var row = next.get(code);
            if (row == null) return false;
            for (var key : target.productFields().path(code)) {
                String field = key.asString();
                if (!product.path(field).equals(row.path(field))) return false;
            }
        }
        return true;
    }

    static ProductChanges apply(ArrayNode originalBase, LocalVersion scheduled, ArrayNode newBase) {
        var original = byCode(originalBase);
        var next = byCode(newBase);
        var target = byCode(scheduled.products());
        boolean noticeChanged = false;
        boolean conflict = !target.keySet().containsAll(original.keySet());
        for (var pair : target.entrySet()) {
            String code = pair.getKey();
            var change = pair.getValue();
            var old = original.get(code);
            var fields = scheduled.productFields().path(code);
            if (fields.isMissingNode()) continue;
            var current = next.get(code);
            if (old == null) {
                if (current != null) conflict = true;
                else next.put(code, change);
                continue;
            }
            if (current == null) {
                conflict = true;
                continue;
            }
            var merged = current.deepCopy();
            for (var key : fields) {
                String field = key.asString();
                if (!current.path(field).equals(old.path(field))) noticeChanged = true;
                if (stopped(current) && field.equals("price") && stopped(change) == stopped(old)) conflict = true;
                merged.set(field, change.path(field));
            }
            next.put(code, merged);
        }
        return new ProductChanges(newBase.arrayNode().addAll(next.values()), noticeChanged, conflict);
    }
}
