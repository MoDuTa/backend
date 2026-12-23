package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.user.CurrentUser;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-TNT-01 지자체 등록, F-TNT-07 지자체 정보 수정. 발급기 잠금으로 등록과 변경의 중복 대조를 직렬화한다. */
@Component
@RequiredArgsConstructor
public class TenantRegistration {
    private final JdbcClient jdbc;

    public record Bounds(
            BigDecimal southLatitude, BigDecimal westLongitude, BigDecimal northLatitude, BigDecimal eastLongitude) {
        void check() {
            if (!within(southLatitude, 90)
                    || !within(northLatitude, 90)
                    || !within(westLongitude, 180)
                    || !within(eastLongitude, 180)
                    || southLatitude.compareTo(northLatitude) >= 0
                    || westLongitude.compareTo(eastLongitude) >= 0) throw TNT_INVALID_INPUT.failure();
        }

        private boolean within(BigDecimal n, int max) {
            return n != null && n.stripTrailingZeros().scale() <= 7 && n.abs().compareTo(BigDecimal.valueOf(max)) <= 0;
        }

        boolean same(Bounds b) {
            return southLatitude.compareTo(b.southLatitude) == 0
                    && northLatitude.compareTo(b.northLatitude) == 0
                    && westLongitude.compareTo(b.westLongitude) == 0
                    && eastLongitude.compareTo(b.eastLongitude) == 0;
        }
    }

    public record Form(
            String tenantName,
            String officialCode,
            Bounds mapBounds,
            String documentNo,
            LocalDate receivedOn,
            List<String> confirmedPastTenantIds,
            Long expectedVersion,
            String reason) {
        void validate(boolean edit) {
            if (!edit && (documentNo == null || mapBounds == null || tenantName == null || officialCode == null))
                throw TNT_INVALID_INPUT.failure();
            if (edit
                    && (expectedVersion == null
                            || expectedVersion < 1
                            || (tenantName == null && officialCode == null && mapBounds == null)))
                throw TNT_INVALID_INPUT.failure();
            if ((documentNo == null) != (receivedOn == null) || (documentNo != null && documentNo.isBlank()))
                throw TNT_INVALID_INPUT.failure();
            if (mapBounds != null) mapBounds.check();
        }
    }

    public record Search(
            String tenantName,
            String officialCode,
            @Nullable String excludeTenantId) {}

    public record Match(
            String tenantId,
            String tenantName,
            String officialCode,
            String operationStatus,
            boolean isNameMatched,
            boolean isCodeMatched,
            @Nullable Instant cleanupCompletedAt) {}

    public record Comparison(String result, List<Match> matches) {}

    public static void master(CurrentUser user) {
        if (user.role() != UserRole.CENTRAL_MASTER) throw TNT_FORBIDDEN.failure();
    }

    public static void id(String id) {
        if (id == null || !id.matches("(?!000)[0-9]{3}")) throw TNT_INVALID_INPUT.failure();
    }

    int lock() {
        return jdbc.sql("SELECT last_issued FROM tenant_counter WHERE counter_id=1 FOR UPDATE")
                .query(Integer.class)
                .single();
    }

    public Comparison compare(Search request) {
        var name = request.tenantName();
        var code = request.officialCode();
        if (request.excludeTenantId() != null) id(request.excludeTenantId());
        if ((name == null && code == null)
                || (name != null && name.isBlank())
                || (code != null && !code.matches("[0-9]{10}"))) throw TNT_INVALID_INPUT.failure();
        var list = jdbc.sql(
                        "SELECT * FROM tenant WHERE (tenant_name=? OR official_code=?) AND tenant_id IS DISTINCT FROM ? ORDER BY tenant_id")
                .params(name, code, Objects.requireNonNullElse(request.excludeTenantId(), "000"))
                .query((r, n) -> new Match(
                        r.getString("tenant_id"),
                        r.getString("tenant_name"),
                        r.getString("official_code"),
                        r.getString("operation_status"),
                        r.getString("tenant_name").equals(name),
                        r.getString("official_code").equals(code),
                        r.getTimestamp("cleanup_completed_at") == null
                                ? null
                                : r.getTimestamp("cleanup_completed_at").toInstant()))
                .list();
        return new Comparison(
                list.isEmpty()
                        ? "NONE"
                        : list.stream().anyMatch(m -> m.cleanupCompletedAt() == null) ? "BLOCKED" : "PAST_RECORD_ONLY",
                list);
    }

    void verify(Search search, List<String> ids) {
        var result = compare(search);
        if ("BLOCKED".equals(result.result())) throw TNT_DUPLICATE_TENANT.failure();
        var expected = result.matches().stream().map(Match::tenantId).toList();
        if (ids == null ? !expected.isEmpty() : ids.size() != expected.size() || !ids.containsAll(expected))
            throw TNT_PAST_RECORD_CONFIRM_REQUIRED.failure();
    }
}
