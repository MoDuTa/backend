package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-01 시민 가입. 번호 검색 키 교체와 같은 번호의 접수를 직렬화한다. */
@Component
@RequiredArgsConstructor
class SignupPhones {
    static String binding(String id, SignupPhones.Phone phone) {
        return AccountInputs.digest("SIGNUP/" + id + "/" + phone.key());
    }

    private final JdbcClient jdbc;
    private final PersonalData data;

    record Phone(String key, long version) {}

    record Owner(String accountId, String status, Instant createdAt) {}

    Phone lock(String value) {
        var version = jdbc.sql("SELECT key_version FROM phone_key_epoch FOR SHARE")
                .query(Long.class)
                .single();
        if (data.version("phone") != version) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        var key = data.digest("phone", version, value);
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,1701))")
                .param(key)
                .query()
                .singleRow();
        return new Phone(key, version);
    }

    // 교체 전 발급한 요청도 발급 당시 검색 키로 대조한다(D-ACC-77).
    List<String> keysSince(String number, Phone current, Instant since) {
        return challengeKeys(number, current, since, "SIGNUP", Set.of());
    }

    // 문자 요청과 인증 사이에 키가 바뀌면 증표에만 쓰인 버전은 phone_challenge에 없다.
    List<String> proofKeys(String number, Phone current, Instant since) {
        return challengeKeys(
                number, current, since, "SIGNUP", current.version() > 1 ? data.phoneKeyVersions() : Set.of());
    }

    List<String> challengeKeys(String number, Phone current, Instant since, String purpose, Set<Long> proofVersions) {
        var keys = new ArrayList<String>();
        keys.add(current.key());
        if (current.version() > 1) {
            var previous = jdbc.sql("""
                    SELECT DISTINCT phone_key_version FROM phone_challenge
                    WHERE purpose=? AND created_at>=? AND phone_key_version<?
                    """)
                    .params(purpose, java.sql.Timestamp.from(since), current.version())
                    .query(Long.class)
                    .list();
            var versions = new HashSet<>(previous);
            for (long version : proofVersions) {
                if (version > 0 && version < current.version()) versions.add(version);
            }
            for (long version : versions) keys.add(data.digest("phone", version, number));
        }
        return keys;
    }

    Phone atVersion(String number, long version) {
        return new Phone(data.digest("phone", version, number), version);
    }

    // PHONE 증표의 인증 참조에는 발급 당시 검색 키 버전만 암호화해 둔다.
    boolean matchesProof(
            String number,
            Phone current,
            String proof,
            String subject,
            @org.jspecify.annotations.Nullable byte[] reference,
            Instant issuedAt) {
        if (current.key().equals(subject)) return true;
        if (reference == null) {
            // 버전 참조를 저장하기 전에 발급된 증표는 당시 문자 인증에 쓴 키도 대조한다.
            return keysSince(number, current, issuedAt.minusSeconds(300)).contains(subject);
        }
        long version = Long.parseLong(data.open("signup_proof", proof, "identity_cipher", reference));
        return version < current.version() && atVersion(number, version).key().equals(subject);
    }

    void available(Phone phone, Instant now) {
        if (owner(phone, now).filter(o -> o.status().equals("WITHDRAWING")).isPresent())
            throw ACC_PHONE_UNAVAILABLE.failure();
    }

    Optional<Owner> owner(Phone phone, Instant now) {
        var found = jdbc.sql(
                        "SELECT a.account_id,a.status,a.created_at FROM account a JOIN citizen_profile p USING(account_id) WHERE p.phone_key=? AND a.status<>'WITHDRAWN' FOR UPDATE OF a,p")
                .param(phone.key())
                .query((r, n) -> new Owner(
                        r.getString(1), r.getString(2), r.getTimestamp(3).toInstant()))
                .optional();
        found.ifPresent(o -> {
            if (o.status().equals("JOINING") && !now.isAfter(o.createdAt().plusSeconds(600)))
                throw ACC_SIGNUP_IN_PROGRESS.failure();
        });
        return found;
    }
}
