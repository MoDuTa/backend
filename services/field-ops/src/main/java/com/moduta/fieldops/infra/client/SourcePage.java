package com.moduta.fieldops.infra.client;

import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-FOP-01·11 커서 누락을 마지막 페이지로 처리하지 않는다. */
public record SourcePage(JsonNode data, @Nullable String next) {
    public static SourcePage read(JsonNode response, Set<String> seen) {
        var data = response.path("data");
        var page = response.path("page");
        var size = page.path("size");
        var cursor = page.path("nextCursor");
        if (!data.isArray()
                || !size.isIntegralNumber()
                || !size.canConvertToInt()
                || size.asInt() < data.size()
                || (!cursor.isNull()
                        && (!cursor.isString()
                                || cursor.asString().isBlank()
                                || data.isEmpty()
                                || !seen.add(cursor.asString())))) throw new IllegalArgumentException("잘못된 사본 페이지");
        return new SourcePage(data, cursor.isNull() ? null : cursor.asString());
    }

    public static String text(JsonNode row, String field) {
        var value = row.path(field);
        if (!value.isString() || value.asString().isBlank()) throw new IllegalArgumentException("원본 필수값 누락 " + field);
        return value.asString();
    }
}
