package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import java.time.Instant;
import java.util.Optional;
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
