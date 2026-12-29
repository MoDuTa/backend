package com.moduta.account.application.staff;

import com.moduta.common.event.consume.UnreadableEventException;
import java.time.*;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-ACC-23 지자체 상태 변경 반영. API-TNT-29와 EV-TNT-02의 번호를 같은 기준으로 비교한다. */
public record TenantChange(
        String tenant,
        long latest,
        long applied,
        String state,
        boolean apply,
        @Nullable Instant ended,
        @Nullable Instant first) {
    public static TenantChange read(@Nullable String tenant, JsonNode node, boolean source) {
        if (tenant == null
                || !tenant.matches("(?!000)[0-9]{3}")
                || !node.path("tenantId").isString()
                || !tenant.equals(node.path("tenantId").asString())) throw invalid();
        String type = source ? "SOURCE" : node.path("changeType").asString("");
        String state = node.path("operationStatus").asString("");
        boolean manage = Set.of("READY", "ACTIVE", "PAUSED").contains(state);
        var flag = node.path("flags").path("isAccountManageAllowed");
        if (!Set.of("SCHEDULE", "REPLACE", "CANCEL", "APPLY", "SOURCE").contains(type)
                || (!source && "SOURCE".equals(type))
                || (!manage && !Set.of("REGISTERED", "ENDED").contains(state))
                || !flag.isBoolean()
                || flag.asBoolean() != manage) throw invalid();
        boolean apply = source || type.equals("APPLY");
        long latest = number(node.path(source ? "latestChangeNo" : "changeNo"));
        long applied = number(node.path("appliedNo"));
        if (latest < applied) throw invalid();
        if (!source) {
            if (apply != (latest == applied)) throw invalid();
            if (apply && state.equals("REGISTERED")) throw invalid();
            if (!apply && state.equals("ENDED")) throw invalid();
        }
        Instant at = date(node, "appliedAt");
        Instant end = date(node, "endedAt");
        if (at == null || state.equals("ENDED") != (end != null)) throw invalid();
        Instant first = source ? date(node, "firstActivatedAt") : null;
        // 등록은 적용 1번이다. 직전 적용이 2번이면 중지 후 재개일 수 없다.
        // 그 밖에는 첫 활성 여부를 추정하지 않고 원본의 firstActivatedAt으로 복구한다.
        if (!source
                && apply
                && state.equals("ACTIVE")
                && node.path("previousAppliedNo").isIntegralNumber()
                && node.path("previousAppliedNo").asLong() == 2) first = at;
        if (first != null && Set.of("REGISTERED", "READY").contains(state)) throw invalid();
        return new TenantChange(tenant, latest, applied, state, apply, end, first);
    }

    private static long number(JsonNode value) {
        if (!value.isIntegralNumber()
                || !value.canConvertToLong()
                || value.asLong() < 1
                || value.asLong() > 9007199254740991L) throw invalid();
        return value.asLong();
    }

    private static @Nullable Instant date(JsonNode node, String field) {
        var value = node.path(field);
        if (value.isMissingNode() || value.isNull()) return null;
        try {
            return OffsetDateTime.parse(value.asString("")).toInstant();
        } catch (DateTimeException ex) {
            throw invalid();
        }
    }

    private static UnreadableEventException invalid() {
        return new UnreadableEventException("지자체 상태와 적용 정보가 일치하지 않습니다");
    }
}
