package com.moduta.payment.application.migration;

import static com.moduta.payment.application.migration.MigratedPaymentCommands.migrated;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.migration.dto.SaveMigratedPaymentCommand;
import com.moduta.payment.application.migration.dto.SaveMigratedPaymentResult;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.migration.MigratedPaymentOutcome;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

/** 두 pod에 함께 온 기존 서비스 결제의 저장 요청. */
@PaymentTest
class SaveMigratedPaymentConcurrencyTest {

    private static final SaveMigratedPaymentCommand COMMAND =
            migrated("R1", "2026-04-24T02:05:15+09:00").build();

    @Autowired
    SaveMigratedPayment saveMigratedPayment;

    @Autowired
    PaymentFixture fixture;

    @RepeatedTest(10)
    @DisplayName("NF-PAY-02 같은 저장 요청이 함께 와도 한 건만 남고 둘 다 같은 결제 번호를 받는다")
    void savesOnce() {
        List<Outcome<SaveMigratedPaymentResult>> outcomes =
                ConcurrentCalls.twice(() -> saveMigratedPayment.execute(COMMAND));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).outcome())
                .containsOnly(MigratedPaymentOutcome.SAVED);
        assertThat(paymentIds(outcomes)).hasSize(1);
        assertThat(fixture.count("migrated_payment")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("D-PAY-27 같은 원본이 다른 번호로 함께 와도 한 건만 남고 늦은 쪽은 처음 건으로 답한다")
    void linksOnce() {
        savesAndLinks(COMMAND.toBuilder().reflectRequestId("R2").build());
    }

    @RepeatedTest(10)
    @DisplayName("D-PAY-27 같은 원본이 지자체 번호까지 다르게 함께 와도 한 건만 남고 늦은 쪽은 처음 건으로 답한다")
    void linksOnceAcrossTenants() {
        savesAndLinks(COMMAND.toBuilder().reflectRequestId("R2").tenantId("015").build());
    }

    @RepeatedTest(10)
    @DisplayName("F-PAY-10 E4 같은 결제가 다른 회원 번호로 함께 와도 한 건만 남고 늦은 쪽은 최종 거절로 답한다")
    void rejectsOtherUserOnce() {
        SaveMigratedPaymentCommand otherUser = COMMAND.toBuilder()
                .reflectRequestId("R2")
                .tenantId("015")
                .userId("U2")
                .build();

        List<Outcome<SaveMigratedPaymentResult>> outcomes = ConcurrentCalls.together(
                () -> saveMigratedPayment.execute(COMMAND), () -> saveMigratedPayment.execute(otherUser));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).outcome())
                .containsExactlyInAnyOrder(MigratedPaymentOutcome.SAVED, MigratedPaymentOutcome.REJECTED);
        assertThat(fixture.count("migrated_payment")).isOne();
    }

    private void savesAndLinks(SaveMigratedPaymentCommand sameOrigin) {
        List<Outcome<SaveMigratedPaymentResult>> outcomes = ConcurrentCalls.together(
                () -> saveMigratedPayment.execute(COMMAND), () -> saveMigratedPayment.execute(sameOrigin));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).outcome())
                .containsExactlyInAnyOrder(MigratedPaymentOutcome.SAVED, MigratedPaymentOutcome.LINKED);
        assertThat(paymentIds(outcomes)).hasSize(1);
        assertThat(fixture.count("migrated_payment")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-PAY-10 E2 같은 번호에 다른 내용이 함께 오면 먼저 저장한 쪽만 남기고 다른 쪽은 거절한다")
    void rejectsDifferentContent() {
        savesAndRejects(COMMAND.toBuilder().legacyPaymentId("L-R9").build());
    }

    @RepeatedTest(10)
    @DisplayName("F-PAY-10 E2 같은 번호가 다른 지자체에서 함께 오면 내용이 같아도 먼저 저장한 쪽만 남기고 다른 쪽은 거절한다")
    void rejectsOtherTenantRequest() {
        savesAndRejects(COMMAND.toBuilder().tenantId("015").build());
    }

    private void savesAndRejects(SaveMigratedPaymentCommand sameRequest) {
        List<Outcome<SaveMigratedPaymentResult>> outcomes = ConcurrentCalls.together(
                () -> saveMigratedPayment.execute(COMMAND), () -> saveMigratedPayment.execute(sameRequest));

        assertThat(outcomes)
                .extracting(Outcome::error)
                .filteredOn(Objects::nonNull)
                .singleElement()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.PAY_MIGRATED_PAYMENT_CONFLICT));
        assertThat(fixture.count("migrated_payment")).isOne();
    }

    private static List<String> paymentIds(List<Outcome<SaveMigratedPaymentResult>> outcomes) {
        return outcomes.stream()
                .map(outcome -> Objects.requireNonNull(
                                Objects.requireNonNull(outcome.value()).saved())
                        .getPaymentId())
                .distinct()
                .toList();
    }
}
