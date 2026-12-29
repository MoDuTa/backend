package com.moduta.account.application.session;

import com.moduta.account.application.session.dto.LoginAdminCommand;
import com.moduta.account.application.session.dto.LoginAdminResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-ACC-03 로그인. 배송기사의 고정 로그인 ID를 확인한 뒤 S2로 세션을 발급한다. */
@Service
@RequiredArgsConstructor
public class LoginDriver {
    private final AdminCredentials credentials;
    private final LoginAdmin issuer;

    public LoginAdminResult execute(LoginAdminCommand command) {
        var verified = credentials.verifyDriver(command.getLoginId(), command.getPassword());
        return issuer.issue(verified, false, null);
    }
}
