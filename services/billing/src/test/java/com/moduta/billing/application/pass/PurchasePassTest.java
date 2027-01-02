package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.copy.FillMissingTenantCopy;
import com.moduta.billing.application.pass.dto.PurchasePassCommand;
import com.moduta.billing.application.pass.dto.PurchasePassResult;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.application.withdrawal.ConfirmWithdrawal;
import com.moduta.billing.application.withdrawal.dto.ConfirmWithdrawalCommand;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@BillingTest
@RecordApplicationEvents
class PurchasePassTest {

    @Autowired
    PurchasePass purchasePass;

    @Autowired
    RequestOrderPayment requestOrderPayment;

    @Autowired
    ApplyPaymentResult applyPaymentResult;

    @Autowired
    ConfirmWithdrawal confirmWithdrawal;

    @Autowired
    PaymentPort payments;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationEvents events;

    @BeforeEach
    void sellPass() {
        fixture.addTenant("001", "ACTIVE");
        fixture.addPolicy("001", 12, 30_000, true);
        answer(call -> new PaymentPort.Created("PAY-1"));
    }

    @Test
    @DisplayName("F-BIL-02 기본 흐름 주문을 결제 대기로 먼저 저장하고 트랜잭션 밖에서 결제를 만든 뒤 결제 번호를 답한다")
    void orders() {
        answer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            assertThat(fixture.texts("SELECT order_id FROM purchase_order WHERE status = 'PENDING'"))
                    .containsExactly(call);
            return new PaymentPort.Created("PAY-1");
        });

        PurchasePassResult result = purchasePass.execute(command("K1", 12).build());

        assertThat(result.getResult()).isEqualTo("ORDERED");
        assertThat(result.isCreated()).isTrue();
        assertThat(result.getStatus()).isEqualTo("PENDING");
        assertThat(result.getPrice()).isEqualTo(30_000);
        assertThat(result.getPaymentId()).isEqualTo("PAY-1");
        assertThat(result.getIsDelayGuided()).isFalse();
        assertThat(result.getPassId()).isNull();
        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("order_id", result.getOrderId())
                .containsEntry("user_id", "U1")
                .containsEntry("tenant_id", "001")
                .containsEntry("request_key", "K1")
                .containsEntry("product_id", "PASS_30D")
                .containsEntry("product_name", "30일권")
                .containsEntry("policy_version", "V12")
                .containsEntry("confirmed_change_seq", 12L)
                .containsEntry("price", 30_000)
                .containsEntry("ride_minutes", 60)
                .containsEntry("valid_days", 30)
                .containsEntry("refund_window_days", 7)
                .containsEntry("partial_refund", "PRORATED")
                .containsEntry("payment_id", "PAY-1")
                .containsEntry("is_delay_guided", false)
                .containsEntry("requested_at", Timestamp.from(START.toInstant()))
                .containsEntry(
                        "next_check_at", Timestamp.from(START.plusMinutes(5).toInstant()));
        verify(payments).createForPass(orderId(result), "U1", "001", 30_000);
        assertThat(fixture.count("pass")).isZero();
        assertThat(events.stream(RequestOrderPayment.Unconfirmed.class)).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-02 A1 같은 요청이 다시 오면 새로 만들지 않고 처음 주문의 지금 상태를 답한다")
    void answersFirstOrder() {
        PurchasePassResult first = purchasePass.execute(command("K1", 12).build());

        PurchasePassResult again = purchasePass.execute(command("K1", 12).build());
        assertThat(again.isCreated()).isFalse();
        assertThat(again.getOrderId()).isEqualTo(first.getOrderId());
        assertThat(again.getPaymentId()).isEqualTo("PAY-1");
        assertThat(again.getStatus()).isEqualTo("PENDING");

        applyPaymentResult.execute(ApplyPaymentResultTest.succeeded(orderId(first)));
        PurchasePassResult completed = purchasePass.execute(command("K1", 12).build());
        assertThat(completed.getStatus()).isEqualTo("COMPLETED");
        assertThat(completed.getPassId())
                .isEqualTo(fixture.texts("SELECT pass_id FROM pass").getFirst());
        assertThat(completed.getIsDelayGuided()).isFalse();
        verify(payments, times(1)).createForPass(anyString(), anyString(), anyString(), anyInt());
        assertThat(fixture.count("purchase_order")).isOne();
    }

    @Test
    @DisplayName("F-BIL-02 A1 살 수 없게 된 뒤에도 같은 요청이면 결제 번호가 없는 주문의 결제를 같은 번호로 다시 요청한다")
    void requestsPaymentAgain() {
        answer(call -> new PaymentPort.Unconfirmed());
        PurchasePassResult first = purchasePass.execute(command("K1", 12).build());
        fixture.addArrears("A1", "U1", "002", 1_500);
        answer(call -> new PaymentPort.Created("PAY-1"));

        PurchasePassResult again = purchasePass.execute(command("K1", 12).build());

        assertThat(again.getOrderId()).isEqualTo(first.getOrderId());
        assertThat(again.getPaymentId()).isEqualTo("PAY-1");
        assertThat(again.getIsDelayGuided()).isFalse();
        verify(payments, times(2)).createForPass(orderId(first), "U1", "001", 30_000);
        // 확인 중으로 안내한 적이 있으므로 최종 결과는 알림으로 보낸다(D-BIL-47)
        assertThat(fixture.row("SELECT * FROM purchase_order")).containsEntry("is_delay_guided", true);
    }

    @Test
    @DisplayName("F-BIL-02 A1 요청 고유값이 같아도 입력이 다르면 거절하고, 다른 회원의 요청이면 따로 본다")
    void separatesRequestKeys() {
        purchasePass.execute(command("K1", 12).build());

        rejected(command("K1", 11), BillingErrorCode.BIL_KEY_CONFLICT);
        rejected(command("K1", 12).tenantId("002"), BillingErrorCode.BIL_KEY_CONFLICT);
        rejected(command("K1", 12).productId("PASS_1D"), BillingErrorCode.BIL_KEY_CONFLICT);
        answer(call -> new PaymentPort.Created("PAY-2"));
        assertThat(purchasePass.execute(command("K1", 12).userId("U2").build()).isCreated())
                .isTrue();
        assertThat(fixture.count("purchase_order")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-BIL-02 A2 0원이면 payment를 부르지 않고 주문을 완료하며 이용권을 한 장 발급한다")
    void issuesFreePass() {
        fixture.addPolicy("001", 13, 0, true);

        PurchasePassResult result = purchasePass.execute(command("K1", 13).build());
        PurchasePassResult again = purchasePass.execute(command("K1", 13).build());

        assertThat(result.getStatus()).isEqualTo("COMPLETED");
        assertThat(result.isCreated()).isTrue();
        assertThat(result.getPrice()).isZero();
        assertThat(result.getPaymentId()).isNull();
        assertThat(result.getIsDelayGuided()).isFalse();
        assertThat(again.getPassId()).isEqualTo(result.getPassId());
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("pass_id", result.getPassId())
                .containsEntry("order_id", result.getOrderId())
                .containsEntry("issue_type", "PURCHASE")
                .containsEntry("status", "ISSUED")
                .containsEntry("price", 0)
                .containsEntry("payment_id", null)
                .containsEntry("paid_at", null)
                .containsEntry("expires_at", null)
                .containsEntry("issued_at", Timestamp.from(START.toInstant()));
        verify(payments, never()).createForPass(any(), any(), any(), anyInt());
    }

    @Test
    @DisplayName("F-BIL-02 E1 탈퇴 처리 중이거나 다른 지자체에라도 미납이 있으면 새 주문을 만들지 않는다")
    void rejectsRestrictedMember() {
        fixture.addArrears("A1", "U1", "002", 1_500);
        rejected(command("K1", 12), BillingErrorCode.BIL_ARREARS_RESTRICTED);

        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        rejected(command("K1", 12), BillingErrorCode.BIL_WITHDRAWAL_IN_PROGRESS);

        assertNothingOrdered();
    }

    @Test
    @DisplayName("F-BIL-02 E1·R-BIL-05 탈퇴가 확정된 뒤 늦게 도착한 구매는 0원이어도 거절하고 이용권을 발급하지 않는다")
    void rejectsWithdrawnMember() {
        fixture.addPolicy("001", 13, 0, true);
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        rejected(command("K1", 13), BillingErrorCode.BIL_WITHDRAWAL_IN_PROGRESS);

        confirmWithdrawal();
        rejected(command("K1", 13), BillingErrorCode.BIL_WITHDRAWAL_IN_PROGRESS);

        assertNothingOrdered();
        assertThat(fixture.count("pass")).isZero();
    }

    @Test
    @DisplayName("F-BIL-02 A1 탈퇴가 확정된 뒤에도 확정 전에 만든 주문의 같은 요청이면 처음 주문을 답하고 새로 발급하지 않는다")
    void answersFirstOrderAfterWithdrawal() {
        fixture.addPolicy("001", 13, 0, true);
        PurchasePassResult first = purchasePass.execute(command("K1", 13).build());
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        confirmWithdrawal();

        PurchasePassResult again = purchasePass.execute(command("K1", 13).build());

        assertThat(again.isCreated()).isFalse();
        assertThat(again.getOrderId()).isEqualTo(first.getOrderId());
        assertThat(again.getPassId()).isEqualTo(first.getPassId());
        assertThat(fixture.texts("SELECT status FROM pass")).containsExactly("VOID");
    }

    @Test
    @DisplayName("F-BIL-02 E1 같은 지자체에 만료 전이거나 환불 중인 이용권이 있으면 새 주문을 만들지 않는다")
    void rejectsOwner() {
        fixture.addPass("P1", "U1", "001");
        rejected(command("K1", 12), BillingErrorCode.BIL_PASS_ALREADY_OWNED);

        fixture.addPass("P2", "U2", "001", "REFUNDING", null, START.minusDays(1));
        rejected(command("K1", 12).userId("U2"), BillingErrorCode.BIL_PASS_ALREADY_OWNED);

        assertThat(fixture.texts("SELECT order_id FROM purchase_order WHERE status = 'PENDING'"))
                .isEmpty();
    }

    @Test
    @DisplayName("F-BIL-02 E1 만료 시각이 된 이용권이나 다른 지자체의 이용권만 있으면 살 수 있다")
    void acceptsExpiredOwner() {
        fixture.addPass("P1", "U1", "001", "ISSUED", START, START.minusDays(2));
        fixture.addPass("P2", "U1", "002");

        assertThat(purchasePass.execute(command("K1", 12).build()).getStatus()).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("F-BIL-02 E1 같은 지자체에 결제 대기 주문이 있으면 다른 요청으로 만들지 않고, 취소된 뒤에는 새 요청으로 산다")
    void rejectsSecondOrder() {
        PurchasePassResult first = purchasePass.execute(command("K1", 12).build());
        rejected(command("K2", 12), BillingErrorCode.BIL_ORDER_PENDING);

        applyPaymentResult.execute(ApplyPaymentResultTest.closed(orderId(first), "EXPIRED"));
        assertThat(purchasePass.execute(command("K1", 12).build()).getCancelReason())
                .isEqualTo("PAYMENT_NOT_COMPLETED");
        answer(call -> new PaymentPort.Created("PAY-2"));
        assertThat(purchasePass.execute(command("K2", 12).build()).getPaymentId())
                .isEqualTo("PAY-2");
    }

    @Test
    @DisplayName("F-BIL-02 E1 확인한 변경 순서가 지금과 다르면 주문하지 않고 새 조건을 답하며, 확인한 뒤 같은 고유값으로 살 수 있다")
    void answersChangedTerms() {
        fixture.addPolicy("001", 13, 35_000, true);

        PurchasePassResult changed = purchasePass.execute(command("K1", 12).build());

        assertThat(changed.getResult()).isEqualTo("TERMS_CHANGED");
        assertThat(changed.isCreated()).isFalse();
        assertThat(changed.getOrderId()).isNull();
        assertThat(changed.getStatus()).isNull();
        assertThat(changed.getIsDelayGuided()).isNull();
        assertThat(changed.getChangeSeq()).isEqualTo(13L);
        assertThat(changed.getCurrentTerms())
                .usingRecursiveComparison()
                .isEqualTo(PurchasePassResult.Terms.builder()
                        .price(35_000)
                        .rideMinutes(60)
                        .validDays(30)
                        .refundWindowDays(7)
                        .partialRefund("PRORATED")
                        .isOnSale(true)
                        .build());
        assertNothingOrdered();
        assertThat(purchasePass.execute(command("K1", 13).build()).getPrice()).isEqualTo(35_000);
    }

    @Test
    @DisplayName("F-BIL-02 E1·F-BIL-14 E1 상품이 사본에 없으면 거절하고, 판매 중지는 변경 순서가 다르면 새 조건으로, 같으면 거절로 답한다")
    void rejectsUnavailableProduct() {
        rejected(command("K1", 12).productId("NONE"), BillingErrorCode.BIL_PRODUCT_NOT_AVAILABLE);
        rejected(command("K1", 12).tenantId("002"), BillingErrorCode.BIL_PRODUCT_NOT_AVAILABLE);

        fixture.addPolicy("001", 13, 30_000, false);
        PurchasePassResult changed = purchasePass.execute(command("K1", 12).build());
        assertThat(changed.getResult()).isEqualTo("TERMS_CHANGED");
        assertThat(changed.getCurrentTerms()).isNotNull();
        assertThat(changed.getCurrentTerms().isOnSale()).isFalse();
        rejected(command("K1", 13), BillingErrorCode.BIL_PRODUCT_NOT_AVAILABLE);

        assertNothingOrdered();
    }

    @Test
    @DisplayName(
            "F-BIL-02 E1·E4 D-BIL-71 막는 사유가 여럿이면 탈퇴, 미납, 보유 이용권, 결제 대기 주문, 없는 상품, 변경 순서, 판매 중지, 지자체 순서로 처음 걸린 하나만 답한다")
    void answersFirstBlockReason() {
        fixture.addTenant("002", "PAUSED");
        fixture.addPolicy("002", 13, 30_000, true);
        rejected(command("K1", 13).tenantId("002"), BillingErrorCode.BIL_TENANT_NOT_PURCHASABLE);

        fixture.addPolicy("002", 14, 30_000, false);
        rejected(command("K1", 14).tenantId("002"), BillingErrorCode.BIL_PRODUCT_NOT_AVAILABLE);
        PurchasePassCommand staleTerms = command("K1", 13).tenantId("002").build();
        assertThat(purchasePass.execute(staleTerms).getResult()).isEqualTo("TERMS_CHANGED");
        rejected(command("K1", 13).tenantId("002").productId("NONE"), BillingErrorCode.BIL_PRODUCT_NOT_AVAILABLE);

        fixture.addPendingOrder("O1", "U1", "002", "PAY-1", false);
        rejected(command("K1", 13).tenantId("002"), BillingErrorCode.BIL_ORDER_PENDING);

        fixture.addPass("P1", "U1", "002");
        rejected(command("K1", 13).tenantId("002"), BillingErrorCode.BIL_PASS_ALREADY_OWNED);

        fixture.addArrears("A1", "U1", "001", 1_500);
        rejected(command("K1", 13).tenantId("002"), BillingErrorCode.BIL_ARREARS_RESTRICTED);

        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        rejected(command("K1", 13).tenantId("002"), BillingErrorCode.BIL_WITHDRAWAL_IN_PROGRESS);
    }

    @Test
    @DisplayName("F-BIL-02 E2 결제 생성이 거절되면 주문을 취소해 사유를 답하고, 새 요청으로 다시 살 수 있다")
    void cancelsRejectedOrder() {
        answer(call -> new PaymentPort.Rejected());

        PurchasePassResult result = purchasePass.execute(command("K1", 12).build());

        assertThat(result.isCreated()).isTrue();
        assertThat(result.getStatus()).isEqualTo("CANCELED");
        assertThat(result.getCancelReason()).isEqualTo("PAYMENT_CREATE_REJECTED");
        assertThat(result.getIsDelayGuided()).isFalse();
        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("closed_at", Timestamp.from(START.toInstant()))
                .containsEntry("next_check_at", null);
        // 화면에서 바로 안 거절은 알리지 않는다
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
        answer(call -> new PaymentPort.Created("PAY-2"));
        assertThat(purchasePass.execute(command("K2", 12).build()).getStatus()).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("F-BIL-02 E2·D-BIL-47 확인 중으로 안내한 주문이 다시 요청에서 거절되면 취소하면서 주문 번호로 결제 실패를 한 번 알린다")
    void alertsRejectionAfterGuide() {
        answer(call -> new PaymentPort.Unconfirmed());
        String orderId = orderId(purchasePass.execute(command("K1", 12).build()));
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
        answer(call -> new PaymentPort.Rejected());

        assertThat(requestOrderPayment.execute(orderId)).isTrue();
        requestOrderPayment.execute(orderId);

        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("status", "CANCELED")
                .containsEntry("cancel_reason", "PAYMENT_CREATE_REJECTED");
        List<OutboxEvents.Saved> alerts = OutboxEvents.all(jdbc);
        assertThat(alerts).hasSize(1);
        OutboxEvents.Saved alert = alerts.getFirst();
        assertThat(alert.eventType()).isEqualTo("EV-BIL-03");
        assertThat(alert.topic()).isEqualTo("central.billing.alert-requested");
        assertThat(alert.messageKey()).isEqualTo("U1");
        assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_PAYMENT_FAILED");
        assertThat(alert.payload().get("target").asString()).isEqualTo("USER");
        assertThat(alert.payload().get("targetUserId").asString()).isEqualTo("U1");
        assertThat(alert.payload().get("causeId").asString()).isEqualTo(orderId);
        assertThat(alert.payload().get("businessId").asString()).isEqualTo(orderId);
        assertThat(alert.payload().get("validUntil").asString()).isEqualTo("2026-12-25T09:00:00+09:00");
        assertThat(alert.payload().get("params").get("sourceType").asString()).isEqualTo("PASS_PURCHASE");
        assertThat(purchasePass.execute(command("K1", 12).build()).getCancelReason())
                .isEqualTo("PAYMENT_CREATE_REJECTED");
    }

    @Test
    @DisplayName("F-BIL-02 E3 결제 생성의 응답을 모르면 주문을 결제 대기로 두고 확인 중으로 답하며, 응답과 따로 다시 요청하게 한다")
    void guidesUnconfirmedOrder() {
        answer(call -> new PaymentPort.Unconfirmed());

        PurchasePassResult result = purchasePass.execute(command("K1", 12).build());

        assertThat(result.isCreated()).isTrue();
        assertThat(result.getStatus()).isEqualTo("PENDING");
        assertThat(result.getPaymentId()).isNull();
        assertThat(result.getIsDelayGuided()).isTrue();
        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("is_delay_guided", true)
                .containsEntry("next_check_at", Timestamp.from(START.toInstant()));
        assertThat(events.stream(RequestOrderPayment.Unconfirmed.class))
                .containsExactly(new RequestOrderPayment.Unconfirmed(orderId(result)));
    }

    @Test
    @DisplayName("F-BIL-02 E3 결제는 만들어졌는데 결제 번호를 저장하지 못해도 주문은 남고, 응답과 따로 다시 요청하게 한다")
    void retriesWhenAnswerIsNotSaved() {
        fixture.addPendingOrder("O2", "U2", "001", "PAY-1", false);

        assertThatExceptionOfType(DataIntegrityViolationException.class)
                .isThrownBy(() -> purchasePass.execute(command("K1", 12).build()));

        String orderId = fixture.texts("SELECT order_id FROM purchase_order WHERE user_id = 'U1'")
                .getFirst();
        assertThat(fixture.row("SELECT * FROM purchase_order WHERE user_id = 'U1'"))
                .containsEntry("status", "PENDING")
                .containsEntry("payment_id", null);
        assertThat(events.stream(RequestOrderPayment.Unconfirmed.class))
                .containsExactly(new RequestOrderPayment.Unconfirmed(orderId));
    }

    @Test
    @DisplayName("F-BIL-02 E4 지금 살 수 없는 지자체거나 적용 시각이 지난 예정이 구매 불가면 거절한다")
    void rejectsRestrictedTenant() {
        fixture.addTenant("002", "PAUSED");
        fixture.addPolicy("002", 12, 30_000, true);
        rejected(command("K1", 12).tenantId("002"), BillingErrorCode.BIL_TENANT_NOT_PURCHASABLE);

        fixture.schedule("001", "PAUSED", START);
        rejected(command("K1", 12), BillingErrorCode.BIL_TENANT_NOT_PURCHASABLE);

        assertNothingOrdered();
        assertThat(events.stream(FillMissingTenantCopy.Requested.class)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {30_000, 0})
    @DisplayName("F-BIL-02 E4 지자체 상태 사본에 없으면 무료여도 주문하지 않고 잠시 후 다시 하게 하며, 응답과 따로 사본을 채우게 한다")
    void asksMissingTenant(int price) {
        fixture.addPolicy("002", 12, price, true);

        rejected(command("K1", 12).tenantId("002"), BillingErrorCode.BIL_TENANT_COPY_MISSING);

        assertNothingOrdered();
        assertThat(events.stream(FillMissingTenantCopy.Requested.class))
                .containsExactly(new FillMissingTenantCopy.Requested("002"));
    }

    @Test
    @DisplayName("F-BIL-02 A1 다시 요청한 결제가 이미 끝났으면 그 결과를 바로 반영해 답한다")
    void appliesClosedPayment() {
        answer(orderId -> new PaymentPort.Closed(ApplyPaymentResultTest.succeeded(orderId)));

        PurchasePassResult result = purchasePass.execute(command("K1", 12).build());

        assertThat(result.getStatus()).isEqualTo("COMPLETED");
        assertThat(result.getPaymentId()).isEqualTo("PAY-1");
        assertThat(result.getPassId())
                .isEqualTo(fixture.texts("SELECT pass_id FROM pass").getFirst());
    }

    @Test
    @DisplayName("F-BIL-18 E1·5단계 결제 생성이 답한 끝난 결제가 주문과 다르면 확인 중으로 안내하고, 뒤에 맞는 성공이 오면 알린다")
    void guidesMismatchedClosedPayment() {
        answer(orderId -> new PaymentPort.Closed(ApplyPaymentResultTest.succeeded(orderId, 29_999)));

        PurchasePassResult result = purchasePass.execute(command("K1", 12).build());

        assertThat(result.getStatus()).isEqualTo("PENDING");
        assertThat(result.getIsDelayGuided()).isTrue();
        assertThat(fixture.row("SELECT * FROM purchase_order")).containsEntry("is_delay_guided", true);
        assertThat(fixture.row("SELECT * FROM ops_case")).containsEntry("case_type", "RESULT_MISMATCH");

        applyPaymentResult.execute(ApplyPaymentResultTest.succeeded(orderId(result)));
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03"))
                .singleElement()
                .satisfies(alert ->
                        assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_PAYMENT_SUCCEEDED"));
    }

    static PurchasePassCommand.PurchasePassCommandBuilder command(String requestKey, long confirmedChangeSeq) {
        return PurchasePassCommand.builder()
                .userId("U1")
                .requestKey(requestKey)
                .tenantId("001")
                .productId("PASS_30D")
                .confirmedChangeSeq(confirmedChangeSeq);
    }

    private interface Answer {
        PaymentPort.Creation to(String orderId);
    }

    private void answer(Answer answer) {
        when(payments.createForPass(any(), any(), any(), anyInt())).thenAnswer(call -> answer.to(call.getArgument(0)));
    }

    private void rejected(PurchasePassCommand.PurchasePassCommandBuilder command, BillingErrorCode expected) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> purchasePass.execute(command.build()))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(expected);
    }

    private void confirmWithdrawal() {
        confirmWithdrawal.execute(ConfirmWithdrawalCommand.builder()
                .userId("U1")
                .withdrawalRequestId("W1")
                .confirmedAt(START)
                .occurredAt(START)
                .build());
    }

    private void assertNothingOrdered() {
        assertThat(fixture.count("purchase_order")).isZero();
        verify(payments, never()).createForPass(any(), any(), any(), anyInt());
    }

    private static String orderId(PurchasePassResult result) {
        assertThat(result.getOrderId()).isNotNull();
        return result.getOrderId();
    }
}
