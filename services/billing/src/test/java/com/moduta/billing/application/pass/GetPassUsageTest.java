package com.moduta.billing.application.pass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.pass.dto.PassUsageResult;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

@BillingTest
class GetPassUsageTest {

    @Autowired
    GetPassUsage getPassUsage;

    @Autowired
    BillingFixture fixture;

    @ParameterizedTest
    @CsvSource({"MARKED,", "USED, R-RQ1", "RELEASED,", "INVALID,"})
    @DisplayName("F-BIL-11 2번 쓰임 원 대여 요청의 지금 상태와 대여 번호를 답한다")
    void answersStatus(String status, String rentalId) {
        fixture.addPass("P1", "U1", "001");
        fixture.addUsage("RQ1", "P1", "U1", "001", status);

        PassUsageResult result = getPassUsage.execute("RQ1", "001");

        assertThat(result.getRentRequestId()).isEqualTo("RQ1");
        assertThat(result.getStatus()).isEqualTo(status);
        assertThat(result.getPassId()).isEqualTo("P1");
        assertThat(result.getRentalId()).isEqualTo(rentalId);
        assertThat(result.getRideMinutes()).isEqualTo(60);
    }

    @Test
    @DisplayName("API-BIL-22 기록이 없거나 다른 지역의 요청이면 사용 기록 없음")
    void hidesOtherTenant() {
        fixture.addPass("P1", "U1", "001");
        fixture.addUsage("RQ1", "P1", "U1", "001", "MARKED");

        assertNotFound("RQ2", "001");
        assertNotFound("RQ1", "002");
    }

    private void assertNotFound(String rentRequestId, String tenantId) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> getPassUsage.execute(rentRequestId, tenantId))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(BillingErrorCode.BIL_USAGE_NOT_FOUND));
    }
}
