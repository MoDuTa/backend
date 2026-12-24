package com.moduta.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.account.domain.SessionState;
import java.time.Instant;
import org.junit.jupiter.api.*;

class SessionStateTest {
    private static final Instant END = Instant.parse("2027-01-01T00:00:00Z");

    private SessionState state(String role, String status, boolean change, boolean ready) {
        return SessionState.builder()
                .accountId("user")
                .roleCode(role)
                .tenantId("001")
                .status(status)
                .changeRequired(change)
                .temporaryExpiresAt(END)
                .ready(ready)
                .versions(SessionState.Versions.builder()
                        .credential(1)
                        .state(2)
                        .session(1)
                        .recordNo(3)
                        .build())
                .login(new SessionState.Login("session", END, null))
                .build();
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인은 만료 경계와 이전 세션을 차단한다")
    void expired() {
        var session = state("TENANT_GENERAL", "ACTIVE", false, true);
        assertThat(session.check("session", 1, END).blockReason()).isEqualTo("SESSION_EXPIRED");
        assertThat(session.check("old", 1, END.minusSeconds(1)).blockReason()).isEqualTo("SESSION_MISMATCH");
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인은 최초 변경과 준비 확인 대기를 구분한다")
    void ready() {
        assertThat(state("TENANT_MASTER", "ACTIVE", true, false).type()).isEqualTo("FIRST_CHANGE_RESTRICTED");
        assertThat(state("TENANT_MASTER", "ACTIVE", false, false).type()).isEqualTo("READY_CHECK_PENDING");
        assertThat(state("TENANT_MASTER", "ACTIVE", false, true).type()).isEqualTo("NORMAL");
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인에서 최초 변경이 필요한 중지 처리 중 기사는 로그아웃만 허용한다")
    void driver() {
        var result = state("DRIVER", "STOPPING", true, true).check("session", 1, END.minusSeconds(1));
        assertThat(result.sessionType()).isEqualTo("PROCESSING_RESTRICTED");
        assertThat(result.isLogoutOnly()).isTrue();
    }
}
