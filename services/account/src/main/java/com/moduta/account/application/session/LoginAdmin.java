package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.session.dto.*;
import com.moduta.account.domain.SessionState;
import com.moduta.account.domain.SessionStore;
import com.moduta.common.core.error.BusinessException;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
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
            SessionStore.Credential verified,
            boolean autoLogin,
            @org.jspecify.annotations.Nullable Long expectedSession) {
        return issue(verified, autoLogin, expectedSession, () -> {});
    }

    LoginAdminResult issue(
            SessionStore.Credential verified,
            boolean autoLogin,
            @org.jspecify.annotations.Nullable Long expectedSession,
            Runnable checkUnderLock) {
        var candidate = sessions.candidate(verified, false);
        for (int attempt = 0; attempt < 3; attempt++) {
            var before = candidate.state();
            if (expectedSession != null && expectedSession != before.sessionVersion())
                throw ACC_SESSION_NOT_ISSUED.failure();
            var replacement = sessions.replace(verified, candidate, autoLogin, checkUnderLock);
            if (replacement.isEmpty()) {
                // 마지막 준비 거절도 만료·자격 변경과 동기화 실패를 구분한다.
                candidate = sessions.candidate(verified, false);
                continue;
            }
            var issued = replacement.get();
            var sid = issued.session().sessionId();
            long version = before.sessionVersion() + 1;
            var result = confirm(verified, sid, version);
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

    // S2 E1. 원본 확인을 마치지 못한 세션은 로그인 결과로 반환하지 않는다.
    private SessionState.Snapshot confirm(SessionStore.Credential verified, String sid, long version) {
        try {
            var checked = check.execute(CheckSessionCommand.builder()
                    .accountId(verified.accountId())
                    .sessionId(sid)
                    .sessionVersion(version)
                    .build());
            if (!"VALID".equals(checked.getResult())) throw ACC_SESSION_NOT_ISSUED.failure();
            return sessions.confirm(verified, sid, version);
        } catch (BusinessException ex) {
            if (ex.getErrorCode() != ACC_SESSION_CHECK_UNAVAILABLE) throw ex;
            throw ACC_SESSION_NOT_ISSUED.failure();
        } catch (DataAccessException ex) {
            throw ACC_SESSION_NOT_ISSUED.failure();
        }
    }
}
