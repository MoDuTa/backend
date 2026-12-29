package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.verifyNoInteractions;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.copy.FillMissingTenantCopy;
import com.moduta.billing.application.pass.dto.PurchaseEligibilityResult;
import com.moduta.billing.application.port.TenantPort;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

@BillingTest
@RecordApplicationEvents
class CheckPurchaseEligibilityTest {

    @Autowired
    CheckPurchaseEligibility checkPurchaseEligibility;

    @Autowired
    TenantPort tenantPort;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationEvents events;

    @Test
    @DisplayName("F-BIL-01 기본 흐름 살 수 있으면 지금 시행 중인 변경 순서와 가격, 환불 기준을 함께 답한다")
    void answersPurchasable() {
        fixture.addTenant("001", "ACTIVE");
        fixture.addPolicy("001", 11, 28_000, true);
        fixture.addPolicy("001", 12, 30_000, true);
        // 아직 시행 전인 버전
        fixture.addPolicy("001", 101, 40_000, true);

        assertThat(check("U1"))
                .usingRecursiveComparison()
                .isEqualTo(PurchaseEligibilityResult.builder()
                        .tenantId("001")
                        .productId("PASS_30D")
                        .isPurchasable(true)
                        .blockReasons(List.of())
                        .changeSeq(12L)
                        .productName("30일권")
                        .price(30_000)
                        .rideMinutes(60)
                        .validDays(30)
                        .refundWindowDays(7)
                        .partialRefund("PRORATED")
                        .build());
        verifyNoInteractions(tenantPort);
    }

    @Test
    @DisplayName("F-BIL-01 E1 살 수 없는 사유를 거절하는 순서로 모두 답하고, 미납이면 전국 합계를 함께 답한다")
    void answersReasons() {
        fixture.addTenant("001", "PAUSED");
        fixture.addPolicy("001", 12, 30_000, false);
        fixture.addArrears("A1", "U1", "002", 1_500);
        fixture.addArrears("A2", "U1", "003", 2_000);
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        fixture.addPass("P1", "U1", "001");
        fixture.addPendingOrder("O1", "U1", "001", null, false);

        PurchaseEligibilityResult result = check("U1");

        assertThat(result.isPurchasable()).isFalse();
        assertThat(result.getBlockReasons())
                .containsExactlyInAnyOrder(
                        "WITHDRAWAL_IN_PROGRESS",
                        "ARREARS",
                        "TENANT_RESTRICTED",
                        "PASS_OWNED",
                        "ORDER_PENDING",
                        "PRODUCT_NOT_ON_SALE");
        assertThat(result.getBlockReasons()).startsWith("WITHDRAWAL_IN_PROGRESS", "ARREARS");
        assertThat(result.getUnpaidTotal()).isEqualTo(3_500L);
        assertThat(result.getPrice()).isEqualTo(30_000);
    }

    @Test
    @DisplayName("F-BIL-01 E1 환불 중인 이용권이 있으면 막고, 만료된 이용권은 막지 않는다")
    void checksOwnedPass() {
        fixture.addTenant("001", "ACTIVE");
        fixture.addPolicy("001", 12, 30_000, true);
        fixture.addPass("P1", "U1", "001", "REFUNDING", null, START.minusDays(1));
        fixture.addPass("P2", "U2", "001", "ISSUED", START, START.minusDays(2));

        assertThat(check("U1").getBlockReasons()).containsExactly("PASS_REFUNDING");
        assertThat(check("U2").isPurchasable()).isTrue();
    }

    @Test
    @DisplayName("F-BIL-01 E1·F-BIL-14 E1 시행 중인 버전이나 상품, 환불 기준이 사본에 없으면 미반영 상품으로 답한다")
    void answersNotSynced() {
        fixture.addTenant("001", "ACTIVE");
        PurchaseEligibilityResult noPolicy = check("U1");
        assertThat(noPolicy.getBlockReasons()).containsExactly("PRODUCT_NOT_SYNCED");
        assertThat(noPolicy.getChangeSeq()).isNull();
        assertThat(noPolicy.getPrice()).isNull();

        fixture.addPolicy("001", 12, 30_000, true);
        PurchaseEligibilityResult noProduct = checkPurchaseEligibility.execute("U1", "001", "NONE");
        assertThat(noProduct.getBlockReasons()).containsExactly("PRODUCT_NOT_SYNCED");
        assertThat(noProduct.getChangeSeq()).isEqualTo(12L);
        assertThat(noProduct.getProductName()).isNull();

        jdbc.sql("UPDATE policy_copy SET refund_window_days = NULL, partial_refund = NULL")
                .update();
        assertThat(check("U1").getBlockReasons()).containsExactly("PRODUCT_NOT_SYNCED");
    }

    @Test
    @DisplayName("F-BIL-01 E2 지자체 상태 사본에 없으면 잠시 후 다시 하게 하고, 응답과 따로 사본을 채우게 한다")
    void asksMissingTenant() {
        fixture.addPolicy("001", 12, 30_000, true);

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> check("U1"))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(BillingErrorCode.BIL_TENANT_COPY_MISSING);

        assertThat(events.stream(FillMissingTenantCopy.Requested.class))
                .containsExactly(new FillMissingTenantCopy.Requested("001"));
        verifyNoInteractions(tenantPort);
    }

    private PurchaseEligibilityResult check(String userId) {
        return checkPurchaseEligibility.execute(userId, "001", "PASS_30D");
    }
}
