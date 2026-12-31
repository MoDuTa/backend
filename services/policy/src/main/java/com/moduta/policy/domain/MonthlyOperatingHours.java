package com.moduta.policy.domain;

import static com.moduta.policy.domain.PolicyError.POL_INVALID_INPUT;

import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** D-POL-12 매년 한국 시간 기준으로 반복하는 신규 대여 운영시간과 휴무. 없는 달은 24시간 운영한다. */
public final class MonthlyOperatingHours {
    public static final String FIELD = "monthlyOperatingHours";
    public static final String ITEM = "MONTHLY_OPERATING_HOURS";
    private static final Pattern TIME = Pattern.compile("(?:[01][0-9]|2[0-3]):[0-5][0-9]");

    private MonthlyOperatingHours() {}

    public static int month(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < 1 || value.asInt() > 12) {
            throw POL_INVALID_INPUT.failure();
        }
        return value.asInt();
    }

    private static SortedMap<Integer, JsonNode> byMonth(JsonNode hours) {
        if (!hours.isArray() || hours.size() > 12) throw POL_INVALID_INPUT.failure();
        var result = new TreeMap<Integer, JsonNode>();
        for (var entry : hours) {
            int month = month(entry.path("month"));
            if (!validSlot(entry) || result.put(month, entry) != null) {
                throw POL_INVALID_INPUT.failure();
            }
        }
        return result;
    }

    private static boolean validSlot(JsonNode slot) {
        // 휴무에는 시각을 두지 않는다. 휴무를 해제하면 해당 월을 빼거나 운영시간을 지정한다.
        if (slot.has("isClosed")) {
            var closed = slot.path("isClosed");
            return slot.size() == 2 && closed.isBoolean() && closed.asBoolean();
        }
        String start = slot.path("startTime").asString("");
        String end = slot.path("endTime").asString("");
        return slot.size() == 3
                && TIME.matcher(start).matches()
                && (TIME.matcher(end).matches() || "24:00".equals(end))
                && !start.equals(end);
    }

    private static ArrayNode sorted(SortedMap<Integer, JsonNode> entries) {
        return JsonNodeFactory.instance.arrayNode().addAll(entries.values());
    }

    public static ArrayNode normalize(JsonNode hours) {
        return sorted(byMonth(hours));
    }

    /** F-POL-17 전체 시간표 교체에서 운영시간을 해제한 달도 변경으로 기록한다. */
    public static List<Integer> changedMonths(JsonNode before, JsonNode after) {
        var left = byMonth(before);
        var right = byMonth(after);
        return java.util.stream.IntStream.rangeClosed(1, 12)
                .filter(month -> !java.util.Objects.equals(left.get(month), right.get(month)))
                .boxed()
                .toList();
    }

    /** 직접 바꾼 달의 누락만 설정 해제다. 직전 버전에서 이어받은 나머지 달은 건드리지 않는다. */
    public static ArrayNode apply(JsonNode before, JsonNode submitted, List<Integer> months) {
        var result = byMonth(before);
        var changes = byMonth(submitted);
        for (int month : months) {
            var entry = changes.get(month);
            if (entry == null) result.remove(month);
            else result.put(month, entry);
        }
        return sorted(result);
    }

    public static boolean previousValuesDiffer(JsonNode before, JsonNode after, List<Integer> months) {
        var left = byMonth(before);
        var right = byMonth(after);
        return months.stream().anyMatch(m -> !java.util.Objects.equals(left.get(m), right.get(m)));
    }
}
