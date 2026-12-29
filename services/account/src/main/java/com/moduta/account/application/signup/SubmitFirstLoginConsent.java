package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.account.infra.client.PolicyClient;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-30 이관 회원 첫 로그인 동의 제출·재개. Policy 호출 전 최초 선택을 확정한다. */
@Service
@RequiredArgsConstructor
public class SubmitFirstLoginConsent {
    private final FirstLoginProofs proofs;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final BusinessNumbers numbers;
    private final PolicyClient policy;
    private final JsonMapper json;
    private final Outbox outbox;

    public record Command(String firstLoginProof, SignupCitizen.@Nullable Consent consent) {
        @Override
        public String toString() {
            return "Consent[redacted]";
        }
    }

    public record Result(String result, String signupRequestId) {}

    private record Application(PolicyClient.Request request, boolean approved) {}

    public Result execute(Command command) {
        var app = tx.execute(s -> reserve(command));
        var request = app.request();
        var approved = new Result("APPROVED", request.signupRequestId());
        if (app.approved()) return approved;
        var pending = new Result("PENDING", request.signupRequestId());
        try {
            var response = policy.record(request);
            var result = response == null ? null : response.data();
            if (result == null
                    || !"RECORDED".equals(result.status())
                    || !request.accountId().equals(result.accountId())
                    || !request.signupRequestId().equals(result.signupRequestId())
                    || result.agreedAt() == null) return pending;
            tx.executeWithoutResult(s -> finish(request, result.agreedAt()));
            return approved;
        } catch (RemoteCallException e) {
            if (e.hasCode("POL_CONSENT_INPUT_CONFLICT")) throw ACC_CONSENT_INPUT_CONFLICT.failure();
            if (!e.hasCode("POL_PRESENTATION_EXPIRED")
                    && !e.hasCode("POL_PRESENTATION_MISMATCH")
                    && !e.hasCode("POL_REQUIRED_NOT_AGREED")
                    && !e.hasCode("POL_CONSENT_CLEARED")
                    && !e.hasCode("POL_MEMBER_WITHDRAWN")) return pending;
            if (tx.execute(s -> finish(request, null))) return approved;
            throw ACC_CONSENT_REJECTED.failure();
        }
    }

    private Application reserve(Command command) {
        var proof = proofs.lock(command.firstLoginProof());
        if (proof.active()) throw ACC_FIRST_LOGIN_UNAVAILABLE.failure();
        var consent = command.consent();
        var existing = proof.request();
        if (existing != null) {
            return jdbc.sql("""
                SELECT presentation_id,selection::text,status FROM first_login_application
                WHERE account_id=? AND signup_request_id=? AND flow_id=? AND status IN ('IN_PROGRESS','APPROVED') FOR UPDATE
                """)
                    .params(proof.user(), existing, proof.flow())
                    .query((r, n) -> {
                        var stored = new SignupCitizen.Consent(
                                "FIRST_LOGIN",
                                proof.flow(),
                                r.getString(1),
                                List.of(json.readValue(r.getString(2), PolicyClient.Choice[].class)));
                        if (consent != null && !consent.equals(stored)) throw ACC_CONSENT_INPUT_CONFLICT.failure();
                        return new Application(
                                request(proof.user(), existing, stored), "APPROVED".equals(r.getString(3)));
                    })
                    .optional()
                    .orElseThrow(ACC_FIRST_LOGIN_PROOF_INVALID::failure);
        }
        if (consent == null
                || !"FIRST_LOGIN".equals(consent.flowType())
                || !proof.flow().equals(consent.flowId())
                || consent.presentationId() == null
                || consent.presentationId().isBlank()
                || consent.presentationId().length() > 40
                || consent.choices() == null
                || consent.choices().isEmpty()) throw ACC_INVALID_REQUEST.failure();
        for (var choice : consent.choices()) {
            if (choice == null
                    || choice.versionId() == null
                    || choice.versionId().isBlank()
                    || choice.itemCode() == null
                    || choice.itemCode().isBlank()
                    || choice.isAgreed() == null) throw ACC_INVALID_REQUEST.failure();
        }
        var id = numbers.next();
        jdbc.sql("""
            INSERT INTO first_login_application(signup_request_id,account_id,flow_id,presentation_id,input_hash,selection,status)
            VALUES(?,?,?,?,?,?::jsonb,'IN_PROGRESS')
            """)
                .params(
                        id,
                        proof.user(),
                        proof.flow(),
                        consent.presentationId(),
                        AccountInputs.digest(json.writeValueAsString(consent)),
                        json.writeValueAsString(consent.choices()))
                .update();
        proofs.bind(proof.hash(), proof.user());
        return new Application(request(proof.user(), id, consent), false);
    }

    private PolicyClient.Request request(String user, String id, SignupCitizen.Consent consent) {
        return new PolicyClient.Request(
                "FIRST_LOGIN", consent.flowId(), consent.presentationId(), id, user, consent.choices());
    }

    // 늦은 응답은 같은 신청에만 적용하고 이미 승인된 결과를 뒤집지 않는다.
    private boolean finish(PolicyClient.Request request, @Nullable Instant agreed) {
        var id = request.signupRequestId();
        var user = jdbc.sql("SELECT account_id FROM account WHERE account_id=? FOR UPDATE")
                .param(request.accountId())
                .query(String.class)
                .optional()
                .orElseThrow(ACC_FIRST_LOGIN_UNAVAILABLE::failure);
        var status = jdbc.sql(
                        "SELECT status FROM first_login_application WHERE account_id=? AND signup_request_id=? FOR UPDATE")
                .params(user, id)
                .query(String.class)
                .optional()
                .orElseThrow(ACC_FIRST_LOGIN_UNAVAILABLE::failure);
        if (status.equals("REJECTED")) throw ACC_CONSENT_REJECTED.failure();
        if (!status.equals("IN_PROGRESS")) return true;
        if (agreed != null) {
            jdbc.sql("UPDATE first_login_application SET status='APPROVED',approved_at=? WHERE signup_request_id=?")
                    .params(Timestamp.from(agreed), id)
                    .update();
            return true;
        }
        jdbc.sql("UPDATE first_login_application SET status='REJECTED' WHERE signup_request_id=?")
                .param(id)
                .update();
        jdbc.sql("""
            UPDATE signup_proof SET status='ISSUED',signup_request_id=NULL,presentation_id=NULL,input_hash=NULL,selection=NULL
            WHERE account_id=? AND signup_request_id=? AND proof_type='FIRST_LOGIN' AND status='IN_USE'
            """).params(user, id).update();
        outbox.add(OutboxEvent.of(
                new EventType<>("EV-ACC-01", 1, SignupAccounts.Cleanup.class),
                "signup-consent-cleanup-requested",
                id,
                new SignupAccounts.Cleanup(user, id, "FIRST_LOGIN", "REJECTED")));
        return false;
    }
}
