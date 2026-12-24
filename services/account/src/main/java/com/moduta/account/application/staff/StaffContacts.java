package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.PersonalData;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-11~16 관리자·배송기사 연락처. 현재 행을 바꿀 때 이전 담당자 기록을 닫는다. */
@Component
@RequiredArgsConstructor
public class StaffContacts {
    private final JdbcClient jdbc;
    private final PersonalData data;

    public record Contact(String name, @Nullable String phone) {
        @Override
        public String toString() {
            return "Contact[redacted]";
        }
    }

    public static String name(@Nullable String value) {
        if (value == null || !value.strip().matches("[^\\p{Cntrl}]{2,30}")) throw ACC_INVALID_REQUEST.failure();
        return value.strip();
    }

    public static String phone(@Nullable String value) {
        if (value == null || !value.matches("[0-9]{10,11}")) throw ACC_INVALID_REQUEST.failure();
        return value;
    }

    public static String requestId(@Nullable String value) {
        if (value == null || !value.matches("(?i)[a-f0-9]{8}-[a-f0-9]{4}-7[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}"))
            throw ACC_INVALID_REQUEST.failure();
        return value.toLowerCase(Locale.ROOT);
    }

    public Contact current(String id, @Nullable String tenantId) {
        return jdbc.sql("""
            SELECT contact_id,name_cipher,phone_cipher FROM staff_contact
            WHERE account_id=? AND tenant_id IS NOT DISTINCT FROM ? AND ended_at IS NULL
            """)
                .param(id)
                .param(tenantId)
                .query((r, n) -> {
                    var pk = Long.toString(r.getLong(1));
                    byte[] phone = r.getBytes(3);
                    return new Contact(
                            data.open("staff_contact", pk, "name_cipher", r.getBytes(2)),
                            phone == null ? null : data.open("staff_contact", pk, "phone_cipher", phone));
                })
                .optional()
                .orElseThrow(ACC_ACCOUNT_NOT_FOUND::failure);
    }

    public void replace(
            String id, String role, @Nullable String tenantId, String name, @Nullable String phone, Instant now) {
        if (role.equals("DRIVER")) {
            var pk = jdbc.sql(
                            "SELECT contact_id FROM staff_contact WHERE account_id=? AND tenant_id=? AND ended_at IS NULL FOR UPDATE")
                    .param(id)
                    .param(tenantId)
                    .query(Long.class)
                    .optional()
                    .orElseThrow(ACC_ACCOUNT_NOT_FOUND::failure);
            jdbc.sql("UPDATE staff_contact SET name_cipher=?,phone_cipher=? WHERE contact_id=? AND tenant_id=?")
                    .param(data.seal("staff_contact", pk.toString(), "name_cipher", name))
                    .param(data.seal(
                            "staff_contact", pk.toString(), "phone_cipher", java.util.Objects.requireNonNull(phone)))
                    .param(pk)
                    .param(tenantId)
                    .update();
            return;
        }
        if (jdbc.sql(
                                "UPDATE staff_contact SET ended_at=? WHERE account_id=? AND tenant_id IS NOT DISTINCT FROM ? AND ended_at IS NULL")
                        .params(Timestamp.from(now), id)
                        .param(tenantId)
                        .update()
                != 1) throw ACC_ACCOUNT_NOT_FOUND.failure();
        add(id, role, tenantId, name, phone);
    }

    public void add(String id, String role, @Nullable String tenantId, String name, @Nullable String phone) {
        var pk = jdbc.sql("SELECT nextval(pg_get_serial_sequence('staff_contact','contact_id'))")
                .query(Long.class)
                .single();
        jdbc.sql("""
            INSERT INTO staff_contact(contact_id,account_id,role_code,tenant_id,name_cipher,phone_cipher)
            OVERRIDING SYSTEM VALUE VALUES (?,?,?,?,?,?)
            """)
                .params(pk, id, role)
                .param(tenantId)
                .param(data.seal("staff_contact", pk.toString(), "name_cipher", name))
                .param(phone == null ? null : data.seal("staff_contact", pk.toString(), "phone_cipher", phone))
                .update();
    }
}
