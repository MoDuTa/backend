package com.moduta.payment.application.migration;

import static com.moduta.payment.application.migration.MigratedPaymentCommands.migrated;
import static com.moduta.payment.application.migration.MigratedPaymentCommands.refunded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

import com.moduta.common.core.error.BusinessException;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.application.migration.dto.FindMigratedPaymentsResult;
import com.moduta.payment.application.migration.dto.MigratedPaymentResult;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.migration.MigratedPaymentOutcome;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** F-PAY-10 기존 서비스 결제 저장의 저장 결과 조회. */
@PaymentTest
class FindMigratedPaymentsTest {

    private static final String CLOSED_AT = "2026-04-24T02:05:15+09:00";

    @Autowired
    SaveMigratedPayment saveMigratedPayment;

    @Autowired
    FindMigratedPayments findMigratedPayments;

    @Test
    @DisplayName("API-PAY-16 물은 순서대로 저장한 값을 답하고 저장한 것이 없는 번호는 '없음'으로 답한다")
    void findsInOrder() {
        MigratedPaymentResult first = save("R1");
        MigratedPaymentResult second = saveMigratedPayment
                .execute(refunded("R2", CLOSED_AT, "2026-05-02").build())
                .saved();

        List<FindMigratedPaymentsResult> results = findMigratedPayments.execute("001", List.of("R2", "없는 번호", "R1"));

        assertThat(results)
                .extracting(FindMigratedPaymentsResult::reflectRequestId, FindMigratedPaymentsResult::outcome)
                .containsExactly(
                        tuple("R2", MigratedPaymentOutcome.SAVED),
                        tuple("없는 번호", MigratedPaymentOutcome.NONE),
                        tuple("R1", MigratedPaymentOutcome.SAVED));
        assertThat(results.get(0).saved()).usingRecursiveComparison().isEqualTo(second);
        assertThat(results.get(1).saved()).isNull();
        assertThat(results.get(2).saved()).usingRecursiveComparison().isEqualTo(first);
    }

    @Test
    @DisplayName("API-PAY-16 다른 지자체의 번호, 연결로 답한 번호, 최종 거절한 번호는 '없음'이다")
    void answersNone() {
        save("R1");
        saveMigratedPayment.execute(
                migrated("R2", CLOSED_AT).legacyPaymentId("L-R1").build());
        saveMigratedPayment.execute(migrated("R3", "2020-01-01T00:00:00+09:00").build());

        assertThat(findMigratedPayments.execute("001", List.of("R2", "R3")))
                .extracting(FindMigratedPaymentsResult::outcome)
                .containsOnly(MigratedPaymentOutcome.NONE);
        assertThat(findMigratedPayments.execute("002", List.of("R1")))
                .singleElement()
                .satisfies(result -> {
                    assertThat(result.outcome()).isEqualTo(MigratedPaymentOutcome.NONE);
                    assertThat(result.saved()).isNull();
                });
    }

    @Test
    @DisplayName("API-PAY-16 다시 참여한 지자체가 연결로 답을 받은 건은 처음 건의 번호로 물어도 '없음'이고, 처음 지자체로 물으면 나온다")
    void answersNoneAfterRejoin() {
        MigratedPaymentResult first = save("R1");
        String firstId = saveMigratedPayment
                .execute(migrated("R2", CLOSED_AT)
                        .legacyPaymentId("L-R1")
                        .tenantId("015")
                        .build())
                .firstReflectRequestId();
        assertThat(firstId).isEqualTo("R1");

        assertThat(findMigratedPayments.execute("015", List.of("R1", "R2")))
                .extracting(FindMigratedPaymentsResult::outcome)
                .containsOnly(MigratedPaymentOutcome.NONE);
        assertThat(findMigratedPayments.execute("001", List.of("R1")))
                .singleElement()
                .satisfies(result ->
                        assertThat(result.saved()).usingRecursiveComparison().isEqualTo(first));
    }

    @Test
    @DisplayName("API-PAY-16 한 번에 100개까지 받고 넘으면 거절한다")
    void limitsCount() {
        List<String> ids =
                IntStream.rangeClosed(1, 101).mapToObj(number -> "R" + number).toList();

        assertThat(findMigratedPayments.execute("001", ids.subList(0, 100))).hasSize(100);
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> findMigratedPayments.execute("001", ids))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.PAY_TOO_MANY_IDS));
    }

    private MigratedPaymentResult save(String requestId) {
        MigratedPaymentResult saved = saveMigratedPayment
                .execute(migrated(requestId, CLOSED_AT).build())
                .saved();
        assertThat(saved).isNotNull();
        return saved;
    }
}
