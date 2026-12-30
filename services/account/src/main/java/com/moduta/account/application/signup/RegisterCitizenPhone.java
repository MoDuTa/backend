package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.AccountInputs;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-32 시민 전화번호 변경 A1(API-ACC-91). 로그인은 별도 요청으로만 한다. */
@Service
@RequiredArgsConstructor
public class RegisterCitizenPhone {
    private final JdbcClient jdbc;
    private final PhoneChange change;

    public record Command(String newPhone, String verificationId, String rephoneProof) {
        @Override
        public String toString() {
            return "RegisterCitizenPhone[redacted]";
        }
    }

    @Transactional
    public PhoneChange.Result execute(Command command) {
        var input = change.input(command.newPhone(), command.verificationId(), command.rephoneProof());
        var id = jdbc.sql(
                        "SELECT account_id FROM signup_proof WHERE proof_hash=? AND proof_type='REPHONE' AND status='ISSUED'")
                .param(input.hash())
                .query(String.class)
                .optional()
                .orElseThrow(ACC_REPHONE_PROOF_INVALID::failure);
        var locked = change.lock(id, input, true);
        // 가입 동의가 없는 REPHONE은 가입 완료 행을 만들지 않고 해당 확인값만 제거한다.
        if (jdbc.sql("""
            DELETE FROM signup_proof WHERE proof_hash=? AND proof_type='REPHONE' AND status='ISSUED'
              AND account_id=? AND subject_key=? AND expires_at>clock_timestamp()
              AND created_at+interval '10 minutes'>clock_timestamp()
            """)
                        .params(
                                input.hash(),
                                id,
                                AccountInputs.digest(id + "/" + locked.state().credentialVersion()))
                        .update()
                != 1) throw ACC_REPHONE_PROOF_INVALID.failure();
        return change.confirm(locked, input, null);
    }
}
