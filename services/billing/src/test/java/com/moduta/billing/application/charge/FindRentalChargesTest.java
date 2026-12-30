package com.moduta.billing.application.charge;

import static com.moduta.billing.application.charge.ApplyChargeTest.charge;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.charge.dto.ChargeStatus;
import com.moduta.billing.application.charge.dto.FindRentalChargesQuery;
import com.moduta.billing.application.charge.dto.RentalChargeResult;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@BillingTest
class FindRentalChargesTest {

    @Autowired
    FindRentalCharges findRentalCharges;

    @Autowired
    ApplyCharge applyCharge;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addCharges() {
        fixture.addPass("P1", "U1", "001");
        applyCharge.execute(charge("R0", 1, 0).build());
        fixture.addArrears("A1", "U1", "001", 3_000);
        fixture.addArrears("A2", "U1", "002", 2_000);
        fixture.addArrears("A3", "U2", "001", 1_000);
    }

    @Test
    @DisplayName("F-BIL-07 1단계 본인 대여의 0원 확정, 미납, 납부 완료를 구분하고 납부 뒤 줄어든 금액과 환불액을 함께 준다")
    void findsMine() {
        jdbc.sql("""
                UPDATE arrears SET status = 'PAID', paid_amount = 2000, amount = 500, payment_id = 'PAY-1',
                       payment_item_id = 'ITEM-1', paid_at = occurred_at, refund_requested_total = 1500, refunded_total = 700
                WHERE arrears_id = 'A2'
                """).update();

        List<RentalChargeResult> found =
                findRentalCharges.execute(FindRentalChargesQuery.ofUser("U1", List.of("001-R0", "A1", "A2", "A1")));

        assertThat(found).hasSize(3);
        assertThat(find(found, "001-R0").getChargeStatus()).isEqualTo(ChargeStatus.NO_CHARGE);
        assertThat(find(found, "001-R0").getAmount()).isZero();
        assertThat(find(found, "001-R0").getArrearsId()).isNull();
        assertThat(find(found, "A1").getChargeStatus()).isEqualTo(ChargeStatus.UNPAID);
        assertThat(find(found, "A1").getAmount()).isEqualTo(3_000);
        assertThat(find(found, "A1").getArrearsId()).isEqualTo("A1");
        assertThat(find(found, "A2").getChargeStatus()).isEqualTo(ChargeStatus.PAID);
        assertThat(find(found, "A2").getAmount()).isEqualTo(500);
        assertThat(find(found, "A2").getRefundRequestedTotal()).isEqualTo(1_500);
        assertThat(find(found, "A2").getRefundedTotal()).isEqualTo(700);
    }

    @Test
    @DisplayName("F-BIL-07 E1 다른 회원의 대여와 아직 확정되지 않은 대여는 똑같이 결과에서 뺀다")
    void hidesOthers() {
        assertThat(findRentalCharges.execute(FindRentalChargesQuery.ofUser("U1", List.of("A3", "001-NONE"))))
                .isEmpty();
    }

    @Test
    @DisplayName("F-BIL-07 E1 지자체 관리자에게는 소속 지자체의 대여만 회원 번호와 함께 준다")
    void findsOfTenant() {
        List<RentalChargeResult> found =
                findRentalCharges.execute(FindRentalChargesQuery.ofTenant("001", List.of("A1", "A2", "A3")));

        assertThat(found)
                .extracting(RentalChargeResult::getRentalId, RentalChargeResult::getUserId)
                .containsExactlyInAnyOrder(tuple("A1", "U1"), tuple("A3", "U2"));
    }

    private static RentalChargeResult find(List<RentalChargeResult> found, String rentalId) {
        return found.stream()
                .filter(charge -> charge.getRentalId().equals(rentalId))
                .findFirst()
                .orElseThrow();
    }
}
