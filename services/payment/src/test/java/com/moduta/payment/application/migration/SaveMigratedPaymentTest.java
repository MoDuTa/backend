package com.moduta.payment.application.migration;

import static com.moduta.payment.PaymentTestConfig.START;
import static com.moduta.payment.application.migration.MigratedPaymentCommands.migrated;
import static com.moduta.payment.application.migration.MigratedPaymentCommands.refunded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.migration.dto.MigratedPaymentResult;
import com.moduta.payment.application.migration.dto.SaveMigratedPaymentCommand;
import com.moduta.payment.application.migration.dto.SaveMigratedPaymentResult;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.migration.MigratedPaymentOutcome;
import com.moduta.payment.domain.migration.MigratedPaymentRejectReason;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-PAY-10 기존 서비스 결제 저장. */
@PaymentTest
class SaveMigratedPaymentTest {

    private static final String CLOSED_AT = "2026-04-24T02:05:15+09:00";

    @Autowired
    SaveMigratedPayment saveMigratedPayment;

    @Autowired
    PaymentFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MovableClock clock;

    @Test
    @DisplayName("F-PAY-10 기본 흐름 처음 온 결제를 저장하고 결제 번호와 저장한 값을 답한다")
    void saves() {
        SaveMigratedPaymentResult result =
                save(refunded("R1", CLOSED_AT, "2026-05-02").build());

        assertThat(result.outcome()).isEqualTo(MigratedPaymentOutcome.SAVED);
        assertThat(result.reflectRequestId()).isEqualTo("R1");
        assertThat(result.rejectReason()).isNull();
        assertThat(result.firstReflectRequestId()).isNull();
        MigratedPaymentResult saved = Objects.requireNonNull(result.saved());
        assertThat(saved.getPaymentId()).hasSize(36);
        assertThat(saved.getUserId()).isEqualTo("U1");
        assertThat(saved.getTenantId()).isEqualTo("001");
        assertThat(saved.getLegacyOrgId()).isEqualTo("ORG_0001");
        assertThat(saved.getSourceSystemId()).isEqualTo("SYS_0001");
        assertThat(saved.getLegacyPaymentId()).isEqualTo("L-R1");
        assertThat(saved.getSourcePassId()).isEqualTo("T00001572");
        assertThat(saved.getProductName()).isEqualTo("정기권 365일(2시간)");
        assertThat(saved.getAmount()).isEqualTo(40000);
        assertThat(saved.getClosedAt()).isEqualTo(CLOSED_AT);
        assertThat(saved.getClosedAtPrecision()).isEqualTo("SECOND");
        assertThat(saved.getLegacyMethod()).isEqualTo("신용카드");
        assertThat(saved.getMethodType()).isEqualTo("CARD");
        assertThat(saved.getRefundCompletedAt()).isEqualTo("2026-05-02T00:00:00+09:00");
        assertThat(saved.getRefundCompletedAtPrecision()).isEqualTo("DATE");
        assertThat(saved.getRefundAmount()).isEqualTo(10000);
        assertThat(saved.getSavedAt()).isEqualTo(START);

        Map<String, Object> row =
                jdbc.sql("SELECT * FROM migrated_payment").query().singleRow();
        assertThat(row)
                .containsEntry("payment_id", saved.getPaymentId())
                .containsEntry("reflect_request_id", "R1")
                .containsEntry("status", "SUCCEEDED");
        assertThat(row.get("updated_at")).isEqualTo(row.get("created_at"));
    }

    @Test
    @DisplayName("R-PAY-07 저장해도 결제, 상태 이력, 이벤트를 만들지 않는다")
    void leavesNothingElse() {
        save(refunded("R1", CLOSED_AT, "2026-05-02").build());

        assertThat(fixture.count("payment")).isZero();
        assertThat(fixture.count("refund")).isZero();
        assertThat(fixture.count("status_history")).isZero();
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-PAY-10 받는 범위 환불하지 않았거나 기존 이용권 번호가 없는 결제는 그 값을 비워 저장한다")
    void savesWithoutOptionalValues() {
        MigratedPaymentResult saved = Objects.requireNonNull(
                save(migrated("R1", CLOSED_AT).sourcePassId(null).build()).saved());

        assertThat(saved.getSourcePassId()).isNull();
        assertThat(saved.getRefundCompletedAt()).isNull();
        assertThat(saved.getRefundCompletedAtPrecision()).isNull();
        assertThat(saved.getRefundAmount()).isNull();
    }

    @Test
    @DisplayName("F-PAY-10 A1 같은 반영 요청 번호로 다시 오면 저장한 때와 똑같이 답한다")
    void answersFirstResult() {
        SaveMigratedPaymentCommand command =
                migrated("R1", "2026-04-24T02:05:15.123456789+09:00").build();
        SaveMigratedPaymentResult first = save(command);
        clock.advance(Duration.ofDays(1));

        SaveMigratedPaymentResult again = save(command);

        assertThat(again).usingRecursiveComparison().isEqualTo(first);
        assertThat(fixture.count("migrated_payment")).isOne();
    }

    @Test
    @DisplayName("F-PAY-10 A2 같은 원본이 다른 반영 요청 번호로 오면 처음 건의 번호를 답하고 새 번호는 저장하지 않는다")
    void linksSameOrigin() {
        MigratedPaymentResult first =
                Objects.requireNonNull(save(migrated("R1", CLOSED_AT).build()).saved());

        for (int attempt = 0; attempt < 2; attempt++) {
            SaveMigratedPaymentResult linked =
                    save(migrated("R2", CLOSED_AT).legacyPaymentId("L-R1").build());

            assertThat(linked.outcome()).isEqualTo(MigratedPaymentOutcome.LINKED);
            assertThat(linked.reflectRequestId()).isEqualTo("R2");
            assertThat(linked.firstReflectRequestId()).isEqualTo("R1");
            assertThat(linked.saved()).usingRecursiveComparison().isEqualTo(first);
        }
        assertThat(jdbc.sql("SELECT reflect_request_id FROM migrated_payment")
                        .query(String.class)
                        .list())
                .containsExactly("R1");
    }

    @Test
    @DisplayName("F-PAY-10 A2 다시 참여해 지자체 번호가 바뀐 뒤 같은 원본이 와도 새로 저장하지 않고 처음 지자체의 건으로 답한다")
    void linksAfterRejoin() {
        MigratedPaymentResult first =
                Objects.requireNonNull(save(migrated("R1", CLOSED_AT).build()).saved());

        SaveMigratedPaymentResult linked = save(migrated("R2", CLOSED_AT)
                .legacyPaymentId("L-R1")
                .tenantId("015")
                .build());

        assertThat(linked.outcome()).isEqualTo(MigratedPaymentOutcome.LINKED);
        assertThat(linked.firstReflectRequestId()).isEqualTo("R1");
        assertThat(linked.saved()).usingRecursiveComparison().isEqualTo(first);
        assertThat(first.getTenantId()).isEqualTo("001");
        assertThat(fixture.count("migrated_payment")).isOne();
    }

    @Test
    @DisplayName("D-PAY-27 대응표가 바뀌어 결제 수단 분류가 달라져도 같은 결제로 보고 처음 저장한 분류를 답한다")
    void linksAfterMethodMappingChange() {
        save(migrated("R1", CLOSED_AT).methodType("KAKAO_PAY").build());

        SaveMigratedPaymentResult linked = save(migrated("R2", CLOSED_AT)
                .legacyPaymentId("L-R1")
                .tenantId("015")
                .methodType("EASY_PAY")
                .build());

        assertThat(linked.outcome()).isEqualTo(MigratedPaymentOutcome.LINKED);
        assertThat(Objects.requireNonNull(linked.saved()).getMethodType()).isEqualTo("KAKAO_PAY");
        assertThat(fixture.count("migrated_payment")).isOne();
    }

    @Test
    @DisplayName("F-PAY-10 E4 같은 결제가 다른 회원 번호로 오면 처음 건을 알려 주지 않고 최종 거절로 답한다. 다시 와도 같다")
    void rejectsOtherUser() {
        save(migrated("R1", CLOSED_AT).build());
        Map<String, Object> before =
                jdbc.sql("SELECT * FROM migrated_payment").query().singleRow();

        for (String tenantId : List.of("015", "015", "001")) {
            SaveMigratedPaymentResult result = save(migrated("R2", CLOSED_AT)
                    .legacyPaymentId("L-R1")
                    .tenantId(tenantId)
                    .userId("U2")
                    .build());

            assertThat(result.reflectRequestId()).isEqualTo("R2");
            assertThat(result.outcome()).isEqualTo(MigratedPaymentOutcome.REJECTED);
            assertThat(result.rejectReason()).isEqualTo(MigratedPaymentRejectReason.USER_MISMATCH);
            assertThat(result.firstReflectRequestId()).isNull();
            assertThat(result.saved()).isNull();
        }
        assertThat(jdbc.sql("SELECT * FROM migrated_payment").query().singleRow())
                .isEqualTo(before);
    }

    @Test
    @DisplayName("F-PAY-10 E2 지자체 번호가 바뀐 뒤 온 같은 원본도 금액이 다르면 회원 번호와 관계없이 409로 거절하고 저장한 건은 그대로 둔다")
    void rejectsDifferentContentAfterRejoin() {
        save(migrated("R1", CLOSED_AT).build());
        Map<String, Object> before =
                jdbc.sql("SELECT * FROM migrated_payment").query().singleRow();
        SaveMigratedPaymentCommand rejoined = migrated("R2", CLOSED_AT)
                .legacyPaymentId("L-R1")
                .tenantId("015")
                .build();

        rejected(rejoined.toBuilder().amount(39000).build());
        rejected(rejoined.toBuilder().amount(39000).userId("U2").build());

        assertThat(jdbc.sql("SELECT * FROM migrated_payment").query().singleRow())
                .isEqualTo(before);
    }

    @Test
    @DisplayName("F-PAY-10 E2 같은 반영 요청 번호이거나 같은 원본인데 내용이 다르면 거절하고 저장한 건은 그대로 둔다")
    void rejectsDifferentContent() {
        save(migrated("R1", CLOSED_AT).build());
        Map<String, Object> before =
                jdbc.sql("SELECT * FROM migrated_payment").query().singleRow();

        rejected(migrated("R1", CLOSED_AT).amount(39000).build());
        rejected(migrated("R1", CLOSED_AT).legacyPaymentId("L-R9").build());
        // 내용이 같아도 같은 번호를 다른 지자체나 다른 회원에게 쓰면 거절한다
        rejected(migrated("R1", CLOSED_AT).tenantId("002").build());
        rejected(migrated("R1", CLOSED_AT).userId("U2").build());
        rejected(migrated("R2", CLOSED_AT).legacyPaymentId("L-R1").amount(39000).build());
        // 처음에 환불 정보를 빼고 보냈으면 나중에 넣어 보내도 고치지 않는다
        rejected(refunded("R1", CLOSED_AT, "2026-05-02").build());

        assertThat(jdbc.sql("SELECT * FROM migrated_payment").query().singleRow())
                .isEqualTo(before);
    }

    @Test
    @DisplayName("D-PAY-27 기존 결제 번호가 같아도 기존 기관이나 기존 시스템이 다르면 다른 원본이다")
    void distinguishesOrigins() {
        save(migrated("R1", CLOSED_AT).legacyPaymentId("701572").build());

        assertThat(save(migrated("R2", CLOSED_AT)
                                .legacyPaymentId("701572")
                                .legacyOrgId("ORG_0002")
                                .build())
                        .outcome())
                .isEqualTo(MigratedPaymentOutcome.SAVED);
        assertThat(save(migrated("R3", CLOSED_AT)
                                .legacyPaymentId("701572")
                                .sourceSystemId("SYS_0002")
                                .build())
                        .outcome())
                .isEqualTo(MigratedPaymentOutcome.SAVED);
    }

    @Test
    @DisplayName("F-PAY-10 E3 처음 온 결제가 보관 기간이 지났으면 저장하지 않고 최종 거절로 답한다. 다시 와도 같다")
    void rejectsExpired() {
        SaveMigratedPaymentCommand command =
                migrated("R1", "2021-12-19T10:00:00+09:00").build();

        for (int attempt = 0; attempt < 2; attempt++) {
            SaveMigratedPaymentResult result = save(command);

            assertThat(result.outcome()).isEqualTo(MigratedPaymentOutcome.REJECTED);
            assertThat(result.rejectReason()).isEqualTo(MigratedPaymentRejectReason.RETENTION_EXPIRED);
            assertThat(result.firstReflectRequestId()).isNull();
            assertThat(result.saved()).isNull();
        }
        assertThat(fixture.count("migrated_payment")).isZero();
        assertThat(save(migrated("R2", "2021-12-19T10:00:00.000001+09:00").build())
                        .outcome())
                .isEqualTo(MigratedPaymentOutcome.SAVED);
        assertThat(save(refunded("R3", "2021-12-01T10:00:00+09:00", "2021-12-20")
                                .build())
                        .outcome())
                .isEqualTo(MigratedPaymentOutcome.SAVED);
    }

    @Test
    @DisplayName("D-PAY-27 저장한 뒤 보관 기간이 지나고 같은 요청이 다시 와도 처음 결과를 답한다. 다른 번호로 온 같은 원본도 같다")
    void answersFirstResultAfterRetention() {
        SaveMigratedPaymentCommand command = migrated("R1", CLOSED_AT).build();
        SaveMigratedPaymentResult first = save(command);
        clock.moveTo(ZonedDateTime.parse("2031-04-25T00:00:00+09:00"));

        assertThat(save(command)).usingRecursiveComparison().isEqualTo(first);
        assertThat(save(command.toBuilder().reflectRequestId("R2").build()).outcome())
                .isEqualTo(MigratedPaymentOutcome.LINKED);
        assertThat(save(migrated("R3", CLOSED_AT).build()).outcome()).isEqualTo(MigratedPaymentOutcome.REJECTED);
    }

    private SaveMigratedPaymentResult save(SaveMigratedPaymentCommand command) {
        return saveMigratedPayment.execute(command);
    }

    private void rejected(SaveMigratedPaymentCommand command) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> save(command))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.PAY_MIGRATED_PAYMENT_CONFLICT));
    }
}
