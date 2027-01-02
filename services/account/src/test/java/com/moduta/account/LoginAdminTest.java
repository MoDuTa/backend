package com.moduta.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.moduta.account.application.port.LoginAudit;
import com.moduta.account.application.session.*;
import com.moduta.account.application.session.dto.LoginAdminCommand;
import com.moduta.account.domain.*;
import com.moduta.account.infra.credential.PasswordVerifier;
import com.moduta.account.infra.session.*;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import java.time.*;
import java.util.Optional;
import org.junit.jupiter.api.*;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class LoginAdminTest {
    private final SessionStore store = mock(SessionStore.class);
    private final SessionCache cache = mock(SessionCache.class);
    private final PasswordVerifier passwords = mock(PasswordVerifier.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private final Clock clock = Clock.systemUTC();
    private final CheckSession check = mock(CheckSession.class);
    private final LoginTokens tokens = new LoginTokens(new BusinessNumbers(clock), mock(SigningKeys.class));
    private final LoginAdmin login = new LoginAdmin(
            new AdminCredentials(store, passwords),
            tokens,
            new ReplaceSession(
                    clock::instant, tokens, store, cache, tx, mock(LoginAudit.class), mock(SessionTermination.class)),
            check);
    private final LoginAdminCommand command =
            LoginAdminCommand.builder().loginId("admin").password("fixture").build();

    private SessionState state(long credentialVersion) {
        return SessionState.builder()
                .accountId("admin")
                .roleCode("CENTRAL_GENERAL")
                .status("ACTIVE")
                .versions(SessionState.Versions.builder()
                        .credential(credentialVersion)
                        .state(1)
                        .session(2)
                        .recordNo(3)
                        .build())
                .login(new SessionState.Login("previous", clock.instant().plusSeconds(120), null))
                .build();
    }

    @BeforeEach
    void prepare() {
        when(store.admin("admin")).thenReturn(Optional.of(new SessionStore.Credential("admin", "phc", 1)));
        when(passwords.matches("fixture", "phc")).thenReturn(true);
        when(store.find("admin", false)).thenReturn(Optional.of(state(1)));
    }

    @Test
    @DisplayName("F-ACC-03 로그인 E5 비밀번호 검증 뒤 자격이 바뀌면 이전 세션을 교체하지 않는다")
    void changedCredential() {
        when(cache.prepare("admin", 4)).thenReturn(true);
        when(store.find("admin", true)).thenReturn(Optional.of(state(2)));
        when(tx.execute(any()))
                .thenAnswer(invocation ->
                        invocation.<TransactionCallback<?>>getArgument(0).doInTransaction(mock()));
        assertThatThrownBy(() -> login.execute(command)).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getErrorCode()).isSameAs(AccountError.ACC_CREDENTIAL_CHANGED);
            assertThat(e.getErrorCode().getStatus()).isEqualTo(409);
            assertThat(e).hasMessage("비밀번호나 세션이 바뀌었습니다. 다시 로그인해 주세요.");
        });
        verify(store, never()).replace(any(), any());
    }

    @Test
    @DisplayName("F-ACC-03 로그인 S2 E3 Redis 변경 준비 실패 시 기존 세션을 유지한다")
    void cacheUnavailable() {
        when(cache.prepare("admin", 4)).thenThrow(new RedisConnectionFailureException("unavailable"));
        assertThatThrownBy(() -> login.execute(command))
                .isInstanceOf(BusinessException.class)
                .hasMessage(AccountError.ACC_SESSION_SYNC_FAILED.getMessage());
        verifyNoInteractions(tx);
    }

    @Test
    @DisplayName("F-ACC-03 로그인 반환 직전 교체된 세션은 성공으로 응답하지 않는다")
    void replacedBeforeReturn() {
        when(cache.prepare("admin", 4)).thenReturn(true);
        when(store.find("admin", true)).thenReturn(Optional.of(state(1)));
        when(tx.execute(any()))
                .thenAnswer(i -> i.<TransactionCallback<?>>getArgument(0).doInTransaction(mock()));
        when(check.execute(any()))
                .thenReturn(com.moduta.account.application.session.dto.CheckSessionResult.builder()
                        .result("VALID")
                        .build());
        assertThatThrownBy(() -> login.execute(command)).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getErrorCode()).isSameAs(AccountError.ACC_SESSION_NOT_ISSUED);
            assertThat(e.getErrorCode().getStatus()).isEqualTo(409);
            assertThat(e).hasMessage("로그인을 완료하지 못했습니다. 다시 로그인해 주세요.");
        });
    }
}
