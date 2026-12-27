package com.moduta.policy.application.operating;

import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-07·08 지자체 운영 정책과 해당 시점의 상품 구성 */
record LocalVersion(
        String versionId,
        @Nullable String reservationId,
        OffsetDateTime effectiveAt,
        String changeKind,
        String body,
        String summary,
        List<String> directChangeItems,
        List<Integer> directChangeMonths,
        List<String> directChangeFields,
        ObjectNode productFields,
        ObjectNode rule,
        ArrayNode products) {
    LocalVersion withFields(List<String> fields, ObjectNode productFields) {
        return new LocalVersion(
                versionId,
                reservationId,
                effectiveAt,
                changeKind,
                body,
                summary,
                directChangeItems,
                directChangeMonths,
                fields,
                productFields,
                rule,
                products);
    }
}
