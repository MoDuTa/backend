package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.domain.*;
import com.moduta.account.infra.client.PolicyClient;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.number.BusinessNumbers;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-01 시민 전화번호 회원가입. 증표의 첫 입력과 가입 요청 번호를 고정한 뒤 트랜잭션 밖에서 동의를 기록한다. */
@Service
@RequiredArgsConstructor
public class SignupCitizen {
    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;
    private final Clock clock;
    private final SignupPhones phones;
    private final SignupAccounts accounts;
    private final TransactionTemplate tx;
    private final Passwords passwords;
    private final PolicyClient policy;
    private final JsonMapper json;
    private final FirstLoginProofs firstLogin;

    public record Consent(String flowType, String flowId, String presentationId, List<PolicyClient.Choice> choices) {}

    public record Command(
            String signupProof,
            String phone,
            String loginId,
            String password,
            String name,
            @Nullable String birthDate,
            Consent consent) {
        @Override
        public String toString() {
            return "Signup[redacted]";
        }
    }

    public record Result(
            String result,
            @Nullable String userId,
            @Nullable String recoveryCode,
            @Nullable String signupRequestId,
            @Nullable String firstLoginProof,
            @Nullable Instant firstLoginProofExpiresAt,
            @Nullable String flowId,
            @Nullable String nextStep) {
        Result(String result, @Nullable String userId, @Nullable String code, String request) {
            this(result, userId, code, request, null, null, null, null);
        }

        @Override
        public String toString() {
            return result;
        }
    }

    record Pending(
            String id,
            String request,
            boolean done,
            @Nullable Result redirect) {
        Pending(String id, String request, boolean done) {
            this(id, request, done, null);
        }

        Result completed(@Nullable String recovery) {
            return new Result("COMPLETED", id, recovery, request);
        }
    }

    record Input(
            String proof, String phone, String login, String name, String birthDate, String hash, Consent consent) {
        @Override
        public String toString() {
            return "Signup[redacted]";
        }
    }

    static String signupBirthDate(@Nullable String value, Instant now) {
        String birthDate = AccountInputs.birthDate(value);
        LocalDate today = now.atZone(ZoneId.of("Asia/Seoul")).toLocalDate();
        if (LocalDate.parse(birthDate).isAfter(today)) throw ACC_INVALID_REQUEST.failure();
        return birthDate;
    }

    private Input validate(Command c) {
        String phone = AccountInputs.phone(c.phone()), login = AccountInputs.login(c.loginId());
        AccountInputs.password(c.password());
        String birthDate = signupBirthDate(c.birthDate(), clock.instant());
        var consent = c.consent();
        if (c.signupProof() == null
                || c.signupProof().isBlank()
                || c.name() == null
                || !c.name().strip().matches("[^\\p{Cntrl}]{2,30}")
                || consent == null
                || !"PHONE".equals(consent.flowType())
                || consent.flowId() == null
                || consent.presentationId() == null
                || consent.presentationId().isBlank()
                || consent.presentationId().length() > 40
                || consent.choices() == null
                || consent.choices().isEmpty()) throw ACC_INVALID_REQUEST.failure();
        for (var x : consent.choices())
            if (x == null
                    || x.versionId() == null
                    || x.versionId().isBlank()
                    || x.itemCode() == null
                    || x.itemCode().isBlank()
                    || x.isAgreed() == null) throw ACC_INVALID_REQUEST.failure();
        var name = c.name().strip();
        // 완료 증표의 기존 해시는 유지한다. 사용 중인 신청의 생년월일은 프로필의 별도 HMAC으로 확인한다.
        String hash = AccountInputs.digest(json.writeValueAsString(List.of(login, name, consent)));
        return new Input(AccountInputs.digest(c.signupProof()), phone, login, name, birthDate, hash, consent);
    }

    public Result execute(Command command) {
        var input = validate(command);
        var app = reserveOrReject(input, command.password());
        if (app.redirect() != null) return app.redirect();
        if (app.done()) return app.completed(null);
        var c = input.consent();
        var request =
                new PolicyClient.Request("PHONE", c.flowId(), c.presentationId(), app.request(), app.id(), c.choices());
        var waiting = new Result("PENDING", null, null, app.request());
        try {
            var result = policy.record(request).data();
            if (result == null
                    || !"RECORDED".equals(result.status())
                    || !app.id().equals(result.accountId())
                    || !app.request().equals(result.signupRequestId())
                    || result.agreedAt() == null) return waiting;
        } catch (RemoteCallException e) {
            if (e.hasCode("POL_CONSENT_INPUT_CONFLICT")) throw ACC_CONSENT_INPUT_CONFLICT.failure();
            boolean cleared = e.hasCode("POL_CONSENT_CLEARED") || e.hasCode("POL_MEMBER_WITHDRAWN");
            if (!cleared
                    && !e.hasCode("POL_PRESENTATION_EXPIRED")
                    && !e.hasCode("POL_PRESENTATION_MISMATCH")
                    && !e.hasCode("POL_REQUIRED_NOT_AGREED")) return waiting;
            tx.executeWithoutResult(s -> {
                phones.lock(input.phone());
                accounts.discard(app.id(), app.request(), "REJECTED", !cleared);
            });
            throw ACC_CONSENT_REJECTED.failure();
        }
        return tx.execute(s -> {
            phones.lock(input.phone());
            int updated = jdbc.sql(
                            "UPDATE signup_proof SET status='USED' WHERE proof_hash=? AND account_id=? AND signup_request_id=? AND status='IN_USE'")
                    .params(input.proof(), app.id(), app.request())
                    .update();
            if (updated == 0) {
                if (!completed(app.id(), app.request())) throw ACC_SIGNUP_PROOF_INVALID.failure();
                return app.completed(null);
            }
            return app.completed(accounts.complete(app.id(), input.phone()));
        });
    }

    private boolean completed(String id, String request) {
        return jdbc.sql(
                        "SELECT EXISTS(SELECT FROM account JOIN signup_proof USING(account_id) WHERE account_id=? AND account.status='ACTIVE' AND signup_proof.status='USED' AND signup_request_id=? AND joined_at+interval '24 hours'>clock_timestamp())")
                .params(id, request)
                .query(Boolean.class)
                .single();
    }

    private Pending reserveOrReject(Input input, String password) {
        Optional<Pending> result;
        try {
            result = tx.execute(s -> reserve(input, password, false));
        } catch (SignupAccounts.PhoneConflict conflict) {
            // 다른 계정이 먼저 번호를 점유했다. 임시 계정은 롤백하고 새 트랜잭션에서 증표와 점유를 재확인한다.
            result = tx.execute(s -> reserve(input, password, true));
        }
        // A4~A7: 번호 점유로 거절한 증표는 예외 응답 전에 무효 처리를 커밋한다.
        return result.orElseThrow(ACC_PHONE_UNAVAILABLE::failure);
    }

    private Optional<Pending> reserve(Input i, String password, boolean recheckOnly) {
        var phone = phones.lock(i.phone());
        var now = clock.instant();
        var existing = jdbc.sql(
                        "SELECT * FROM signup_proof WHERE proof_hash=? AND proof_type='PHONE' AND flow_id=? FOR UPDATE")
                .params(i.proof(), i.consent().flowId())
                .query((r, n) -> {
                    var state = r.getString("status");
                    if (state.equals("INVALID")
                            || !phones.matchesProof(
                                    i.phone(),
                                    phone,
                                    i.proof(),
                                    r.getString("subject_key"),
                                    r.getBytes("identity_cipher"),
                                    r.getTimestamp("created_at").toInstant())) throw ACC_SIGNUP_PROOF_INVALID.failure();
                    if (state.equals("ISSUED")
                            && now.isBefore(r.getTimestamp("expires_at").toInstant())) return Optional.<Pending>empty();
                    if (!i.hash().equals(r.getString("input_hash"))
                            || !(state.equals("USED") || state.equals("IN_USE")))
                        throw ACC_SIGNUP_PROOF_INVALID.failure();
                    return Optional.of(new Pending(
                            r.getString("account_id"), r.getString("signup_request_id"), state.equals("USED")));
                })
                .optional()
                .orElseThrow(ACC_SIGNUP_PROOF_INVALID::failure);
        if (existing.isPresent()) {
            var app = existing.get();
            if (app.done()) {
                if (!completed(app.id(), app.request())) throw ACC_SIGNUP_PROOF_INVALID.failure();
            } else if (!passwords.matches(password, accounts.pendingPasswordHash(app.id(), i.phone(), i.birthDate()))) {
                throw ACC_SIGNUP_PROOF_INVALID.failure();
            }
            return existing;
        }
        var owner = phones.owner(phone, now);
        if (owner.isPresent()) {
            // 10분 이하의 가입 처리 중 계정은 owner에서 이미 거절했다.
            if (!owner.get().status().equals("JOINING")) {
                int changed = jdbc.sql(
                                "UPDATE signup_proof SET status='INVALID' WHERE proof_hash=? AND proof_type='PHONE' AND status='ISSUED'")
                        .param(i.proof())
                        .update();
                if (changed != 1) throw ACC_SIGNUP_PROOF_INVALID.failure();
                if ("FIRST_LOGIN".equals(owner.get().status())) {
                    var user = owner.get().accountId();
                    var issued =
                            firstLogin.issue(user, new FirstLoginProofs.Identity(i.phone(), i.name(), i.birthDate()));
                    if (issued.failure() == null)
                        return Optional.of(new Pending(
                                user,
                                "",
                                false,
                                new Result(
                                        "FIRST_LOGIN_REQUIRED",
                                        null,
                                        null,
                                        null,
                                        issued.token(),
                                        issued.expires(),
                                        issued.flow(),
                                        issued.next())));
                }
                return Optional.empty();
            }
        }
        // 재확인 시 점유가 사라졌으면 기존 증표는 유지하고 새 신청을 자동으로 만들지 않는다.
        if (recheckOnly) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        owner.ifPresent(o -> accounts.discardExpiredSignup(o.accountId()));
        String id = numbers.next(), request = numbers.next();
        if (jdbc.sql(
                                "INSERT INTO account(account_id,role_code,status,login_id,password_hash) VALUES (?,'CITIZEN','JOINING',?,?) ON CONFLICT (login_id) WHERE login_id IS NOT NULL DO NOTHING")
                        .params(id, i.login(), passwords.hash(password))
                        .update()
                != 1) throw ACC_LOGIN_ID_TAKEN.failure();
        accounts.profile(id, phone, i.phone(), i.name(), i.birthDate(), now);
        jdbc.sql(
                        "UPDATE signup_proof SET status='IN_USE',account_id=?,signup_request_id=?,presentation_id=?,input_hash=?,selection=?::jsonb WHERE proof_hash=?")
                .params(
                        id,
                        request,
                        i.consent().presentationId(),
                        i.hash(),
                        json.writeValueAsString(i.consent().choices()),
                        i.proof())
                .update();
        return Optional.of(new Pending(id, request, false));
    }
}
