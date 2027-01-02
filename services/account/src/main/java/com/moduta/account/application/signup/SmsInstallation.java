package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.InstallationRequest;
import com.moduta.account.domain.AccountInputs;
import com.moduta.account.domain.InstallationSignature;
import com.moduta.account.domain.PersonalData;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-06 시민 비밀번호 재설정·F-ACC-33 시민 계정 복구·F-ACC-36 시민 아이디 찾기. 문자와 별도로 서명을 한 번만 접수한다. */
@Component
@RequiredArgsConstructor
final class SmsInstallation {
    private final InstallationRequest request;
    private final PersonalData data;
    private final JdbcClient jdbc;

    enum Step {
        CHECK("API-ACC-81", ""),
        RESET("API-ACC-14", "RESET"),
        FIND_ID("API-ACC-90", "FIND_ID"),
        RECOVERY("API-ACC-83", "RECOVERY");

        final String api;
        final String purpose;

        Step(String api, String purpose) {
            this.api = api;
            this.purpose = purpose;
        }
    }

    private static boolean needsProof(String purpose) {
        return "RESET".equals(purpose) || "FIND_ID".equals(purpose) || "RECOVERY".equals(purpose);
    }

    byte @Nullable [] bind(String id, String purpose, String flow) {
        if (!request.enabled() || !needsProof(purpose)) return null;
        var key = InstallationSignature.requireKey(request.publicKey());
        return data.seal("phone_challenge", id, "installation_cipher", key + "\n" + flow);
    }

    // 업무 트랜잭션과 외부 호출 전에 별도로 커밋한다. 장애 후에는 새 nonce로만 재시도할 수 있다.
    void accept(String id, Step step, String idempotencyKey) {
        if (!request.enabled()) return;
        var row = jdbc.sql("""
                SELECT purpose,installation_cipher,expires_at<=clock_timestamp() FROM phone_challenge
                WHERE challenge_id=?
                """)
                .param(id)
                .query((rs, n) -> new Binding(rs.getString(1), rs.getBytes(2), rs.getBoolean(3)))
                .optional()
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
        if (step == Step.CHECK && !needsProof(row.purpose)) return;
        if (step != Step.CHECK && !row.purpose.equals(step.purpose)) throw ACC_CODE_NOT_VERIFIED.failure();
        if (row.expired) {
            ExpireLookupChallenges.discardExpiredMessage(jdbc, id);
            throw ACC_CODE_NOT_VERIFIED.failure();
        }
        var nonce = request.nonce();
        var signature = request.signature();
        var body = request.bodyDigest();
        if (row.cipher == null || nonce == null || signature == null || body == null || request.publicKey() != null)
            throw ACC_CODE_NOT_VERIFIED.failure();
        var parts = data.open("phone_challenge", id, "installation_cipher", row.cipher)
                .split("\n", 2);
        if (parts.length != 2) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        InstallationSignature.verify(
                parts[0], row.purpose, step.api, id, parts[1], nonce, body, idempotencyKey, signature);

        // 다른 Pod가 먼저 접수한 nonce는 조건부 갱신으로, 잠금 대기 중 만료는 트리거로 거절한다.
        int updated = jdbc.sql("""
                UPDATE phone_challenge
                SET installation_nonces=coalesce(installation_nonces,'[]'::jsonb) || jsonb_build_array(cast(:hash AS text))
                WHERE challenge_id=:id AND purpose=:purpose AND installation_cipher=:cipher
                  AND expires_at>clock_timestamp()
                  AND NOT coalesce(installation_nonces,'[]'::jsonb) @> jsonb_build_array(cast(:hash AS text))
                """)
                .param("hash", AccountInputs.digest(id + "/" + nonce))
                .param("id", id)
                .param("purpose", row.purpose)
                .param("cipher", row.cipher)
                .update();
        if (updated != 1) {
            ExpireLookupChallenges.discardExpiredMessage(jdbc, id);
            throw ACC_CODE_NOT_VERIFIED.failure();
        }
    }

    @RequiredArgsConstructor
    private static final class Binding {
        final String purpose;
        final byte @Nullable [] cipher;
        final boolean expired;
    }
}
