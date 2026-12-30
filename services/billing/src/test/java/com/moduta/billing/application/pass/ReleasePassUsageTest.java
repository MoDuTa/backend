package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.pass.dto.MarkPassUsageCommand;
import com.moduta.billing.application.pass.dto.ReleasePassUsageCommand;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.UnprocessableEventException;
import com.moduta.common.core.error.BusinessException;
import java.sql.Timestamp;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

@BillingTest
class ReleasePassUsageTest {

    @Autowired
    ReleasePassUsage releasePassUsage;

    @Autowired
    MarkPassUsage markPassUsage;

    @Autowired
    BillingFixture fixture;

    @BeforeEach
    void addPass() {
        fixture.addPass("P1", "U1", "001");
    }

    @Test
    @DisplayName("F-BIL-15 1단계 실패로 끝난 대여 요청의 사용 표시를 풀고, 같은 해제가 다시 와도 그대로다")
    void releases() {
        fixture.addUsage("001-RQ1", "P1", "U1", "001", "MARKED");

        release("001-RQ1", "U1");
        release("001-RQ1", "U1");

        assertThat(fixture.row("SELECT * FROM pass_usage"))
                .containsEntry("status", "RELEASED")
                .containsEntry("rental_id", null)
                .containsEntry("closed_at", Timestamp.from(START.toInstant()));
    }

    @Test
    @DisplayName("F-BIL-15 1단계 해제가 사용 표시보다 먼저 와도 기록해 두어, 늦게 온 사용 표시를 거절한다")
    void releasesBeforeMark() {
        release("001-RQ1", "U1");

        assertThat(fixture.row("SELECT * FROM pass_usage"))
                .containsEntry("status", "RELEASED")
                .containsEntry("user_id", "U1")
                .containsEntry("tenant_id", "001");
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> markPassUsage.execute(MarkPassUsageCommand.builder()
                        .rentRequestId("001-RQ1")
                        .userId("U1")
                        .tenantId("001")
                        .passId("P1")
                        .build()))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(BillingErrorCode.BIL_USAGE_RELEASED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"USED", "INVALID"})
    @DisplayName("F-BIL-15 E1 이미 대여가 확정됐거나 무효로 끝난 요청의 해제는 버린다")
    void ignoresAfterRide(String status) {
        fixture.addUsage("001-RQ1", "P1", "U1", "001", status);

        release("001-RQ1", "U1");

        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", status);
    }

    @Test
    @DisplayName("F-BIL-15 1단계 탈퇴로 회원 번호가 비어 와도 이용권의 회원으로 해제한다")
    void releasesWithdrawnUser() {
        release("001-RQ1", null);

        assertThat(fixture.row("SELECT * FROM pass_usage"))
                .containsEntry("status", "RELEASED")
                .containsEntry("user_id", "U1");
    }

    @ParameterizedTest
    @CsvSource({"001, 002-RQ1, P1, U1", "002, 002-RQ1, P1, U1", "001, 001-RQ1, P9, U1", "001, 001-RQ1, P1, U2"})
    @DisplayName("F-BIL-15 1단계 번호, 이용권, 회원의 지자체가 어긋난 해제는 반영하지 않는다")
    void refusesMismatch(String tenantId, String rentRequestId, String passId, String userId) {
        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> releasePassUsage.execute(ReleasePassUsageCommand.builder()
                        .tenantId(tenantId)
                        .rentRequestId(rentRequestId)
                        .passId(passId)
                        .userId(userId)
                        .build()));

        assertThat(fixture.count("pass_usage")).isZero();
    }

    private void release(String rentRequestId, @Nullable String userId) {
        releasePassUsage.execute(ReleasePassUsageCommand.builder()
                .tenantId("001")
                .rentRequestId(rentRequestId)
                .passId("P1")
                .userId(userId)
                .build());
    }
}
