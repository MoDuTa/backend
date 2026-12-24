package com.moduta.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.moduta.account.application.staff.*;
import com.moduta.account.domain.AccountError;
import com.moduta.common.core.error.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class FindStaffRequestTest {
    @Test
    @DisplayName("S4·S6 E2 발급·변경 원본 조회 트랜잭션을 열 수 없으면 미접수 대신 확인 불가를 안내한다")
    void unavailable() {
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenThrow(new CannotCreateTransactionException("unavailable"));
        var results = new FindStaffRequest(
                mock(StaffAccess.class),
                mock(StaffContacts.class),
                mock(JdbcClient.class),
                new TransactionTemplate(manager));
        var actor = new StaffActor("manager", "TENANT_MASTER", "001", "session", 1L);
        assertThatThrownBy(() -> results.execute(
                        actor, "TENANT_MASTER", "0193d4e7-1da0-7fa4-a501-f4c7b1632308", "ISSUE_DRIVER", null))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getErrorCode()).isSameAs(AccountError.ACC_RESULT_UNCONFIRMED);
                    assertThat(e.getErrorCode().getStatus()).isEqualTo(503);
                });
    }
}
