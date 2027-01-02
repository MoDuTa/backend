package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.ACC_TEMPORARY_UNAVAILABLE;

import com.moduta.account.domain.PersonalData;
import java.sql.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;

/** F-ACC-12 관리자 계정 조회, F-ACC-15 배송기사 계정 조회의 권한 확인을 마친 결과. */
public record StaffRow(
        String accountId,
        String loginId,
        String name,
        String roleCode,
        @Nullable String tenantId,
        @Nullable String phone,
        String status,
        boolean isChangeRequired,
        OffsetDateTime issuedAt,
        OffsetDateTime updatedAt,
        @Nullable String stopReason,
        @Nullable OffsetDateTime temporaryExpiresAt,
        @Nullable Long stateVersion,
        @Nullable String currentStopRequestId,
        @Nullable Stop lastStopRequest) {
    public record Stop(
            String stopRequestId,
            String status,
            OffsetDateTime requestedAt,
            @Nullable String stopReason,
            @Nullable String rejectReason,
            @Nullable Integer loadCount) {}

    static final String SELECT = """
            SELECT a.account_id, a.login_id, a.tenant_id, a.role_code, a.status, a.is_change_required,
                   a.created_at, a.updated_at, a.stop_reason, a.temporary_expires_at, a.state_version,
                   c.contact_id, c.name_cipher, c.phone_cipher
            """;

    static final String FROM = """
            FROM account a JOIN LATERAL (
             SELECT * FROM staff_contact sc WHERE sc.account_id=a.account_id
             AND sc.tenant_id IS NOT DISTINCT FROM a.tenant_id
             ORDER BY sc.contact_id DESC LIMIT 1
            ) c ON c.name_cipher IS NOT NULL AND (c.ended_at IS NULL OR
             (a.stop_reason='TERMINATED' AND a.role_code IN ('TENANT_MASTER','DRIVER')
              AND EXISTS (SELECT 1 FROM tenant_followup f WHERE f.tenant_id=a.tenant_id AND f.ended_at=c.ended_at)))
            """;

    static String name(ResultSet r, PersonalData data) throws SQLException {
        return data.open("staff_contact", r.getString("contact_id"), "name_cipher", r.getBytes("name_cipher"));
    }

    private static OffsetDateTime time(Timestamp t) {
        return t.toInstant().atOffset(ZoneOffset.ofHours(9));
    }

    private static @Nullable Stop stop(ResultSet r) throws SQLException {
        String id = r.getString("stop_id");
        if (id == null) return null;
        String status = r.getString("stop_status");
        String reason = "CONFIRMED".equals(status)
                ? java.util.Objects.requireNonNullElse(r.getString("confirmed_reason"), "ADMIN")
                : null;
        return new Stop(
                id,
                status,
                time(r.getTimestamp("requested_at")),
                reason,
                r.getString("result_reason"),
                r.getObject("load_count", Integer.class));
    }

    static StaffRow read(ResultSet r, PersonalData data, String name, boolean detail) throws SQLException {
        String role = r.getString("role_code");
        String reason = r.getString("stop_reason");
        String phone = null;
        if ("DRIVER".equals(role)) {
            byte[] value = r.getBytes("phone_cipher");
            if (value == null) throw ACC_TEMPORARY_UNAVAILABLE.failure();
            phone = data.open("staff_contact", r.getString("contact_id"), "phone_cipher", value);
        }
        boolean canChange = switch (role) {
            case "TENANT_GENERAL", "CENTRAL_GENERAL", "ACCOUNT_OPERATOR", "BILLING_OPERATOR" ->
                !"TERMINATED".equals(reason);
            default -> false;
        };
        Timestamp expires = r.getTimestamp("temporary_expires_at");
        boolean required = r.getBoolean("is_change_required");
        return new StaffRow(
                r.getString("account_id"),
                r.getString("login_id"),
                name,
                role,
                r.getString("tenant_id"),
                phone,
                r.getString("status"),
                required,
                time(r.getTimestamp("created_at")),
                time(r.getTimestamp("updated_at")),
                reason,
                required && expires != null ? time(expires) : null,
                detail && canChange ? r.getLong("state_version") : null,
                detail && "ADMIN".equals(reason) && "DRIVER".equals(role) ? r.getString("current_stop") : null,
                detail && "DRIVER".equals(role) ? stop(r) : null);
    }

    @Override
    public String toString() {
        return "StaffRow[redacted]";
    }
}
