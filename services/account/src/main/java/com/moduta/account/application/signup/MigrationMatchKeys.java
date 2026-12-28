package com.moduta.account.application.signup;

import com.moduta.account.domain.PersonalData;
import com.moduta.common.core.error.BusinessException;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-29 이관 회원 일괄 등록. D-ACC-77 검사 당시 대조값을 원천으로 검증한 뒤 버전을 맞춘다. */
@Component
@RequiredArgsConstructor
class MigrationMatchKeys {
    private final JdbcClient jdbc;
    private final PersonalData data;

    private record Keys(
            String phone,
            long phoneVersion,
            @Nullable String name,
            @Nullable Long nameVersion,
            @Nullable String birth,
            @Nullable Long birthVersion) {}

    private Keys keys(
            String phone,
            @Nullable String name,
            @Nullable String birth,
            long phoneVersion,
            @Nullable Long nameVersion,
            @Nullable Long birthVersion) {
        return new Keys(
                data.digest("phone", phoneVersion, phone),
                phoneVersion,
                name == null
                        ? null
                        : data.digest(
                                "identity",
                                Objects.requireNonNull(nameVersion),
                                "PHONE_NAME",
                                phone,
                                name.replaceAll("(?U)\\s+", "")),
                nameVersion,
                birth == null
                        ? null
                        : data.digest(
                                "birth-date", Objects.requireNonNull(birthVersion), "PHONE_BIRTH_DATE", phone, birth),
                birthVersion);
    }

    private record ProfileVersions(
            @Nullable Long name, @Nullable Long birth) {}

    boolean align(
            String tenant, String check, String source, String phone, @Nullable String name, @Nullable String birth) {
        var old = jdbc.sql("""
            SELECT phone_key,phone_key_version,identity_key,identity_key_version,birth_date_key,birth_date_key_version
            FROM migration_match WHERE tenant_id=? AND check_id=? AND source_id=? AND result='CLEAR' FOR UPDATE
            """)
                .params(tenant, check, source)
                .query((r, n) -> new Keys(
                        r.getString(1),
                        r.getLong(2),
                        r.getString(3),
                        r.getObject(4, Long.class),
                        r.getString(5),
                        r.getObject(6, Long.class)))
                .single();
        if ((name == null) != (old.nameVersion() == null) || (birth == null) != (old.birthVersion() == null))
            return false;
        try {
            if (!old.equals(keys(phone, name, birth, old.phoneVersion(), old.nameVersion(), old.birthVersion())))
                return false;
            // 이름과 생년월일은 독립적으로 교체된다. 기존 프로필은 저장한 버전으로 대조한다.
            long phoneVersion = data.version("phone");
            var profile = name == null && birth == null
                    ? Optional.<ProfileVersions>empty()
                    : jdbc.sql("""
                    SELECT identity_key_version,birth_date_key_version FROM citizen_profile
                    WHERE phone_key=? AND phone_key_version=? AND verified_at IS NOT NULL FOR UPDATE
                    """)
                            .params(data.digest("phone", phoneVersion, phone), phoneVersion)
                            .query((r, n) ->
                                    new ProfileVersions(r.getObject(1, Long.class), r.getObject(2, Long.class)))
                            .optional();
            var current = keys(
                    phone,
                    name,
                    birth,
                    phoneVersion,
                    name == null ? null : profile.map(ProfileVersions::name).orElseGet(() -> data.version("identity")),
                    birth == null
                            ? null
                            : profile.map(ProfileVersions::birth).orElseGet(() -> data.version("birth-date")));
            if (old.equals(current)) return true;
            return jdbc.sql("""
                UPDATE migration_match SET phone_key=?,phone_key_version=?,identity_key=?,identity_key_version=?,
                       birth_date_key=?,birth_date_key_version=?
                WHERE tenant_id=? AND check_id=? AND source_id=?
                  AND phone_key=? AND phone_key_version=?
                  AND identity_key IS NOT DISTINCT FROM ? AND identity_key_version IS NOT DISTINCT FROM ?
                  AND birth_date_key IS NOT DISTINCT FROM ? AND birth_date_key_version IS NOT DISTINCT FROM ?
                """)
                            .param(current.phone())
                            .param(current.phoneVersion())
                            .param(current.name())
                            .param(current.nameVersion())
                            .param(current.birth())
                            .param(current.birthVersion())
                            .param(tenant)
                            .param(check)
                            .param(source)
                            .param(old.phone())
                            .param(old.phoneVersion())
                            .param(old.name())
                            .param(old.nameVersion())
                            .param(old.birth())
                            .param(old.birthVersion())
                            .update()
                    == 1;
        } catch (BusinessException unavailable) {
            return false;
        }
    }

    List<String> phoneKeys(String phone) {
        var current = data.version("phone");
        var keys = new ArrayList<String>();
        keys.add(data.digest("phone", current, phone));
        if (current > 1) {
            for (long version : data.phoneKeyVersions()) {
                if (version > 0 && version < current) keys.add(data.digest("phone", version, phone));
            }
        }
        return keys;
    }

    boolean alignStored(String tenant, String check, String source) {
        if (jdbc.sql("SELECT key_version FROM phone_key_epoch FOR SHARE")
                        .query(Long.class)
                        .single()
                != data.version("phone")) return false;
        var row = jdbc.sql("""
             SELECT phone_cipher,name_cipher,birth_date_cipher FROM migration_source
             WHERE tenant_id=? AND source_id=? AND NOT is_closed AND account_id IS NULL FOR UPDATE
             """)
                .params(tenant, source)
                .query((r, n) -> new byte[][] {r.getBytes(1), r.getBytes(2), r.getBytes(3)})
                .optional();
        if (row.isEmpty() || row.get()[0] == null) return false;
        var cipher = row.get();
        try {
            return align(
                    tenant,
                    check,
                    source,
                    data.open("migration_source", source, "phone_cipher", cipher[0]),
                    cipher[1] == null ? null : data.open("migration_source", source, "name_cipher", cipher[1]),
                    cipher[2] == null ? null : data.open("migration_source", source, "birth_date_cipher", cipher[2]));
        } catch (BusinessException unavailable) {
            return false;
        }
    }
}
