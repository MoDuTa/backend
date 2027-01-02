package com.moduta.tenant.infra.client;

import com.moduta.tenant.domain.tenant.RentalHandoverCheck.*;
import java.time.*;
import java.time.format.DateTimeParseException;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-TNT-12 정리 확인. API-RNT-55의 명시적 null과 누락을 구분하고 허용한 값만 옮긴다. */
public record RentalHandoverResponse(
        Status status, @Nullable Verification verification) {
    public static RentalHandoverResponse parse(String tenantId, long appliedNo, JsonNode data) {
        try {
            require(data != null && data.isObject() && data.path("prevTenantId").isString());
            if (!tenantId.equals(data.path("prevTenantId").asString()))
                return new RentalHandoverResponse(Status.MISMATCH, null);
            boolean switched = flag(data, "isSwitched");
            if (data.path("endAppliedNo").isNull()) {
                require(!switched);
                for (String field : new String[] {
                    "verifyRound",
                    "isPassed",
                    "verifiedAt",
                    "sourceCount",
                    "receivedCount",
                    "missingCount",
                    "mismatchCount",
                    "queryResults",
                    "switchedAt",
                    "invalidatedAt",
                    "hasLinkedRides",
                    "hasViewableRides"
                }) require(data.path(field).isNull());
                return new RentalHandoverResponse(Status.NO_RECORD, null);
            }
            JsonNode end = data.path("endAppliedNo");
            require(end.isIntegralNumber() && end.canConvertToLong());
            if (end.asLong() != appliedNo) return new RentalHandoverResponse(Status.MISMATCH, null);
            JsonNode results = data.path("queryResults");
            Verification value = new Verification(
                    count(data, "verifyRound"),
                    flag(data, "isPassed"),
                    time(data, "verifiedAt"),
                    count(data, "sourceCount"),
                    count(data, "receivedCount"),
                    count(data, "missingCount"),
                    count(data, "mismatchCount"),
                    new QueryResults(
                            role(results, "citizen"), role(results, "tenantAdmin"), role(results, "centralAdmin")),
                    switched,
                    optionalTime(data, "switchedAt"),
                    optionalTime(data, "invalidatedAt"),
                    flag(data, "hasLinkedRides"),
                    flag(data, "hasViewableRides"));
            return new RentalHandoverResponse(Status.CHECKED, value);
        } catch (IllegalArgumentException | DateTimeParseException ex) {
            return new RentalHandoverResponse(Status.INVALID, null);
        }
    }

    private static RoleResult role(JsonNode results, String name) {
        JsonNode role = results.path(name);
        return new RoleResult(count(role, "checkedCount"), flag(role, "isSuccess"));
    }

    private static int count(JsonNode data, String name) {
        JsonNode n = data.path(name);
        require(n.isIntegralNumber() && n.canConvertToInt() && n.asInt() >= 0);
        return n.asInt();
    }

    private static boolean flag(JsonNode data, String name) {
        JsonNode n = data.path(name);
        require(n.isBoolean());
        return n.asBoolean();
    }

    private static @Nullable Instant optionalTime(JsonNode data, String name) {
        return data.path(name).isNull() ? null : time(data, name);
    }

    private static Instant time(JsonNode data, String name) {
        require(data.path(name).isString());
        return OffsetDateTime.parse(data.path(name).asString()).toInstant();
    }

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException();
    }
}
