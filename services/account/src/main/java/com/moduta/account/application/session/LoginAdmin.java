package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.session.dto.*;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-ACC-03 로그인. 재시도마다 세션 버전을 원본에서 다시 읽고 마지막으로 반환할 세션을 대조한다. */
@Service
@RequiredArgsConstructor
public class LoginAdmin {
    private final AdminCredentials credentials;
    private final LoginTokens tokens;
    private final ReplaceSession sessions;
    private final CheckSession check;

    public LoginAdminResult execute(LoginAdminCommand command) {
        var verified = credentials.verify(command.getLoginId(), command.getPassword());
        return issue(verified, false, null);
    }

    LoginAdminResult issue(
            com.moduta.account.domain.SessionStore.Credential verified,
            boolean autoLogin,
            @org.jspecify.annotations.Nullable Long expectedSession) {
        for (int attempt = 0; attempt < 3; attempt++) {
            var before = sessions.state(verified, false);
            if (expectedSession != null && expectedSession != before.sessionVersion())
                throw ACC_SESSION_NOT_ISSUED.failure();
            var issued = tokens.issue(before, autoLogin);
            if (!sessions.replace(verified, before, issued.session(), autoLogin)) continue;
            var sid = issued.session().sessionId();
            long version = before.sessionVersion() + 1;
            var checked = check.execute(CheckSessionCommand.builder()
                    .accountId(verified.accountId())
                    .sessionId(sid)
                    .sessionVersion(version)
                    .build());
            if (!"VALID".equals(checked.getResult())) throw ACC_SESSION_NOT_ISSUED.failure();
            var result = sessions.confirm(verified, sid, version);
            String type = Objects.requireNonNull(result.sessionType());
            tokens.checkBeforeReturn();
            return LoginAdminResult.builder()
                    .accessToken(issued.access())
                    .refreshToken(issued.refresh())
                    .accessExpiresAt(issued.accessExpiry())
                    .sessionAbsoluteExpiresAt(issued.session().expiry())
                    .sessionType(type)
                    .roleCode(Objects.requireNonNull(result.roleCode()))
                    .tenantId(result.tenantId())
                    .changeRequired(type.equals("FIRST_CHANGE_RESTRICTED"))
                    .readyPending(type.equals("READY_CHECK_PENDING"))
                    .build();
        }
        throw ACC_SESSION_SYNC_FAILED.failure();
    }
}
