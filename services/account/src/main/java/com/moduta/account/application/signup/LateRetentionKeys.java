package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.ACC_TEMPORARY_UNAVAILABLE;

import com.moduta.account.domain.PersonalData;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-29 이관 회원 일괄 등록 P5. 종전 등록의 지연 대조 거래에서만 키 버전을 맞춘다. */
@Component
@RequiredArgsConstructor
class LateRetentionKeys {
    private final JdbcClient jdbc;
    private final PersonalData data;
    private final MigrationMatchKeys keys;

    private record Profile(
            String check, String oldPhone, MigrationMatchKeys.Keys current, MigrationMatchKeys.Keys original) {}

    // 소유자·원천·요청 잠금 뒤 호출한다. 이전 키와 암호문을 모두 확인하기 전에는 쓰지 않는다.
    Runnable align(
            String tenant,
            String source,
            String owner,
            String request,
            long phoneVersion,
            @Nullable Long nameVersion,
            @Nullable Long birthVersion) {
        var profile = jdbc.sql("""
            SELECT m.check_id,m.phone_key,p.phone_key,p.phone_key_version,p.identity_key,p.identity_key_version,
                   p.birth_date_key,p.birth_date_key_version,p.phone_cipher,p.name_cipher,p.birth_date_cipher
            FROM migration_request r JOIN migration_match m USING(tenant_id,source_id,check_id)
            JOIN citizen_profile p USING(account_id)
            WHERE r.tenant_id=? AND r.source_id=? AND r.account_id=? AND r.request_id=?
              AND p.verified_at IS NOT NULL AND p.identity_key_source='PHONE_NAME'
              AND p.phone_cipher IS NOT NULL AND m.result='CLEAR'
            FOR UPDATE OF p,m
            """)
                .params(tenant, source, owner, request)
                .query((r, n) -> {
                    var current = new MigrationMatchKeys.Keys(
                            r.getString(3),
                            r.getLong(4),
                            r.getString(5),
                            r.getObject(6, Long.class),
                            r.getString(7),
                            r.getObject(8, Long.class));
                    boolean changeName = nameVersion != null && !nameVersion.equals(current.nameVersion());
                    boolean changeBirth = birthVersion != null && !birthVersion.equals(current.birthVersion());
                    String phone = data.open("citizen_profile", owner, "phone_cipher", r.getBytes(9));
                    String name = changeName ? open(owner, "name_cipher", r.getBytes(10), current.nameVersion()) : null;
                    String birth = changeBirth
                            ? open(owner, "birth_date_cipher", r.getBytes(11), current.birthVersion())
                            : null;
                    var verified = keys.derive(
                            phone, name, birth, current.phoneVersion(), current.nameVersion(), current.birthVersion());
                    var original = keys.derive(phone, name, birth, phoneVersion, nameVersion, birthVersion);
                    if (!current.phone().equals(verified.phone())
                            || !r.getString(2).equals(original.phone())
                            || (changeName && !Objects.equals(current.name(), verified.name()))
                            || (changeBirth && !Objects.equals(current.birth(), verified.birth())))
                        throw ACC_TEMPORARY_UNAVAILABLE.failure();

                    return new Profile(r.getString(1), r.getString(2), current, original);
                })
                .optional()
                .orElseThrow(ACC_TEMPORARY_UNAVAILABLE::failure);
        var current = profile.current();
        var original = profile.original();
        boolean changeIdentity = original.name() != null || original.birth() != null;
        // 전국 전화번호 검색 키는 변경하지 않는다. 동일 번호임을 확인한 이 검사 행만 대조 중에 맞춘다.
        boolean changePhone = phoneVersion != current.phoneVersion();
        if (changePhone) phoneKey(tenant, source, profile.check(), current.phone(), current.phoneVersion());
        if (changeIdentity) identity(owner, original);
        return () -> {
            if (changeIdentity) identity(owner, current);
            if (changePhone) phoneKey(tenant, source, profile.check(), profile.oldPhone(), phoneVersion);
        };
    }

    private String open(String owner, String column, byte @Nullable [] cipher, @Nullable Long version) {
        if (cipher == null || version == null) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        return data.open("citizen_profile", owner, column, cipher);
    }

    private void phoneKey(String tenant, String source, String check, String key, long version) {
        if (jdbc.sql("""
             UPDATE migration_match SET phone_key=?,phone_key_version=?
             WHERE tenant_id=? AND source_id=? AND check_id=?
             """).params(key, version, tenant, source, check).update() != 1)
            throw new IllegalStateException("missing locked migration match");
    }

    private void identity(String owner, MigrationMatchKeys.Keys values) {
        if (jdbc.sql("""
              UPDATE citizen_profile SET identity_key=coalesce(?,identity_key),
                identity_key_version=coalesce(?,identity_key_version),
                birth_date_key=coalesce(?,birth_date_key),birth_date_key_version=coalesce(?,birth_date_key_version)
              WHERE account_id=?
              """)
                        .param(values.name())
                        .param(values.name() == null ? null : values.nameVersion())
                        .param(values.birth())
                        .param(values.birth() == null ? null : values.birthVersion())
                        .param(owner)
                        .update()
                != 1) throw new IllegalStateException("missing locked profile");
    }
}
