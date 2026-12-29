package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.ACC_LOGIN_FAILED;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.domain.SessionStore;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** F-ACC-03 로그인. 존재하지 않는 계정도 같은 비밀번호 검증 단계를 거친다. */
@Component
public class AdminCredentials {
    private final SessionStore store;
    private final Passwords passwords;
    private final String dummy;

    public AdminCredentials(SessionStore store, Passwords passwords) {
        this.store = store;
        this.passwords = passwords;
        this.dummy = passwords.hash(UUID.randomUUID().toString());
    }

    SessionStore.Credential verify(String loginId, String password) {
        return verify(store.admin(loginId), password);
    }

    SessionStore.Credential verifyDriver(String loginId, String password) {
        return verify(store.driver(loginId), password);
    }

    SessionStore.Credential verifyCitizen(String loginId, String password) {
        return verify(store.citizen(loginId), password);
    }

    private SessionStore.Credential verify(java.util.Optional<SessionStore.Credential> credential, String password) {
        if (!passwords.matches(
                        password, credential.map(SessionStore.Credential::hash).orElse(dummy))
                || credential.isEmpty()) throw ACC_LOGIN_FAILED.failure();
        return credential.orElseThrow();
    }
}
