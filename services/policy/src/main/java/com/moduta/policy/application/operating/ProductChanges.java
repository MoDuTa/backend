package com.moduta.policy.application.operating;

import java.util.*;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-07 S1 같은 예약에 담긴 상품 변경도 해당 상품의 직접 바꾼 항목만 이어 붙인다. */
record ProductChanges(ArrayNode products, boolean noticeChanged, boolean conflict) {
    private static final List<String> FIELDS =
            List.of("productName", "productType", "price", "rideMinutes", "validityDays", "saleStatus");

    private static Map<String, ObjectNode> byCode(ArrayNode rows) {
        var result = new TreeMap<String, ObjectNode>();
        for (var row : rows) result.put(row.path("productCode").asString(), (ObjectNode) row);
        return result;
    }

    static ProductChanges apply(ArrayNode originalBase, ArrayNode scheduled, ArrayNode newBase) {
        var original = byCode(originalBase);
        var next = byCode(newBase);
        var target = byCode(scheduled);
        boolean noticeChanged = false;
        boolean conflict = !target.keySet().containsAll(original.keySet());
        for (var pair : target.entrySet()) {
            String code = pair.getKey();
            var change = pair.getValue();
            var old = original.get(code);
            if (change.equals(old)) continue;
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
            for (String field : FIELDS) {
                if (old.path(field).equals(change.path(field))) continue;
                if (!current.path(field).equals(old.path(field))) noticeChanged = true;
                if ("STOPPED".equals(current.path("saleStatus").asString()) && field.equals("price")) conflict = true;
                merged.set(field, change.path(field));
            }
            next.put(code, merged);
        }
        return new ProductChanges(scheduled.arrayNode().addAll(next.values()), noticeChanged, conflict);
    }
}
