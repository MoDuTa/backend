package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-01 전화번호 가입 가능 확인 */
@Service
@RequiredArgsConstructor
public class CheckSignupPhone {
    private final SignupPhones phones;
    private final Clock clock;
    private final TransactionTemplate tx;

    public void execute(String value) {
        var phone = AccountInputs.phone(value);
        tx.executeWithoutResult(s -> phones.available(phones.lock(phone), clock.instant()));
    }
}
