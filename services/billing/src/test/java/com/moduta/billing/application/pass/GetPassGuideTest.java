package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.copy.FillMissingTenantCopy;
import com.moduta.billing.application.pass.dto.PassGuideResult;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

@BillingTest
@RecordApplicationEvents
class GetPassGuideTest {

    @Autowired
    GetPassGuide getPassGuide;

    @Autowired
    BillingFixture fixture;

    @Autowired
    ApplicationEvents events;

    @BeforeEach
    void openTenant() {
        fixture.addTenant("001", "ACTIVE");
    }

    @Test
    @DisplayName("F-BIL-03 A1 쓸 수 있는 이용권이 있으면 대여로 안내하고 구매는 보유로 막는다")
    void guidesToRide() {
        fixture.addPass("P1", "U1", "001", "ISSUED", START.plusHours(3), START.minusDays(1));

        PassGuideResult guide = getPassGuide.execute("U1", "001");

        assertThat(guide.getTenantId()).isEqualTo("001");
        assertThat(guide.isCanRide()).isTrue();
        assertThat(guide.isCanPurchase()).isFalse();
        assertThat(guide.getBlockReasons()).containsExactly("PASS_OWNED");
        assertThat(guide.getPassId()).isEqualTo("P1");
        assertThat(guide.getDisplayStatus()).isEqualTo("VALID");
        assertThat(guide.getExpiresAt()).isEqualTo(START.plusHours(3));
        assertThat(guide.getUnpaidTotal()).isNull();
    }

    @Test
    @DisplayName("F-BIL-03 A1 이용권이 없거나 만료됐으면 구매로 안내한다")
    void guidesToPurchase() {
        PassGuideResult none = getPassGuide.execute("U1", "001");
        assertThat(none.isCanPurchase()).isTrue();
        assertThat(none.isCanRide()).isFalse();
        assertThat(none.getBlockReasons()).containsExactly("PASS_NOT_FOUND");
        assertThat(none.getPassId()).isNull();
        assertThat(none.getDisplayStatus()).isNull();

        fixture.addPass("P2", "U2", "001", "ISSUED", START, START.minusDays(2));
        PassGuideResult expired = getPassGuide.execute("U2", "001");
        assertThat(expired.isCanPurchase()).isTrue();
        assertThat(expired.isCanRide()).isFalse();
        assertThat(expired.getBlockReasons()).containsExactly("PASS_EXPIRED");
        assertThat(expired.getDisplayStatus()).isEqualTo("EXPIRED");
    }

    @Test
    @DisplayName("F-BIL-03 A1 전국에 미납이 있거나 탈퇴 처리 중이면 구매와 대여를 모두 막는다")
    void restrictsMember() {
        fixture.addPass("P1", "U1", "001");
        fixture.addArrears("A1", "U1", "002", 1_500);
        PassGuideResult unpaid = getPassGuide.execute("U1", "001");
        assertThat(unpaid.isCanPurchase()).isFalse();
        assertThat(unpaid.isCanRide()).isFalse();
        assertThat(unpaid.getBlockReasons()).containsExactlyInAnyOrder("ARREARS", "PASS_OWNED");
        assertThat(unpaid.getDisplayStatus()).isEqualTo("UNAVAILABLE");
        assertThat(unpaid.getUnpaidTotal()).isEqualTo(1_500L);

        fixture.addWithdrawalLock("U2", "W1", "PROCESSING");
        PassGuideResult withdrawing = getPassGuide.execute("U2", "001");
        assertThat(withdrawing.isCanPurchase()).isFalse();
        assertThat(withdrawing.isCanRide()).isFalse();
        assertThat(withdrawing.getBlockReasons()).containsExactlyInAnyOrder("WITHDRAWAL_IN_PROGRESS", "PASS_NOT_FOUND");
    }

    @Test
    @DisplayName("F-BIL-03 A1 결제 대기 주문이나 환불 중인 이용권이 있으면 그 사유로 막는다")
    void guidesRunningTrade() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", false);
        PassGuideResult pending = getPassGuide.execute("U1", "001");
        assertThat(pending.isCanPurchase()).isFalse();
        assertThat(pending.isCanRide()).isFalse();
        assertThat(pending.getBlockReasons()).containsExactlyInAnyOrder("ORDER_PENDING", "PASS_NOT_FOUND");
        assertThat(pending.getPendingOrderId()).isEqualTo("O1");

        fixture.addPass("P2", "U2", "001", "REFUNDING", null, START.minusDays(1));
        PassGuideResult refunding = getPassGuide.execute("U2", "001");
        assertThat(refunding.isCanPurchase()).isFalse();
        assertThat(refunding.isCanRide()).isFalse();
        assertThat(refunding.getBlockReasons()).containsExactly("PASS_REFUNDING");
        assertThat(refunding.getDisplayStatus()).isEqualTo("REFUNDING");
    }

    @Test
    @DisplayName("F-BIL-03 A1 지금 운영하지 않는 지자체면 이용권이 있어도 구매와 대여를 모두 막는다")
    void restrictsTenant() {
        fixture.addPass("P1", "U1", "001");
        fixture.schedule("001", "ENDED", START);

        PassGuideResult guide = getPassGuide.execute("U1", "001");

        assertThat(guide.isCanPurchase()).isFalse();
        assertThat(guide.isCanRide()).isFalse();
        assertThat(guide.getBlockReasons()).containsExactlyInAnyOrder("TENANT_RESTRICTED", "PASS_OWNED");
        assertThat(guide.getDisplayStatus()).isEqualTo("UNAVAILABLE");
    }

    @Test
    @DisplayName("F-BIL-03 E1 지자체 상태 사본에 없으면 가능 여부를 답하지 않고, 응답과 따로 사본을 채우게 한다")
    void asksMissingTenant() {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> getPassGuide.execute("U1", "002"))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(BillingErrorCode.BIL_TENANT_COPY_MISSING);

        assertThat(events.stream(FillMissingTenantCopy.Requested.class))
                .containsExactly(new FillMissingTenantCopy.Requested("002"));
    }
}
