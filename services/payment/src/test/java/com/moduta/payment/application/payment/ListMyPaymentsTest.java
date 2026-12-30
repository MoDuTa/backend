package com.moduta.payment.application.payment;

import static com.moduta.payment.TransactionRows.split;
import static com.moduta.payment.application.migration.MigratedPaymentCommands.migrated;
import static com.moduta.payment.application.migration.MigratedPaymentCommands.refunded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.TransactionRows;
import com.moduta.payment.application.migration.SaveMigratedPayment;
import com.moduta.payment.application.migration.dto.SaveMigratedPaymentCommand;
import com.moduta.payment.application.payment.dto.ListMyPaymentsCommand;
import com.moduta.payment.application.payment.dto.ListedPaymentResult;
import com.moduta.payment.domain.PaymentErrorCode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-PAY-03 내 결제·환불 내역 조회. 지금은 2026-12-19 10:00이다. */
@PaymentTest
class ListMyPaymentsTest {

    @Autowired
    ListMyPayments listMyPayments;

    @Autowired
    SaveMigratedPayment saveMigratedPayment;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MovableClock clock;

    TransactionRows rows;

    @BeforeEach
    void setUp() {
        rows = new TransactionRows(jdbc);
    }

    @Test
    @DisplayName("F-PAY-03 기본 흐름 여러 지자체의 결제를 최신순으로, 항목은 저장한 순서로, 환불은 접수 시각의 최신순으로 답한다")
    void listsMine() {
        rows.addSucceeded("P1", "001", "2026-12-01T10:01:00+09:00", split(2100, 900));
        rows.addSucceeded("P2", "002", "2026-12-03T10:01:00+09:00", split(3000, 0), split(0, 1000));
        rows.addCompletedRefund("F1", "P1", "2026-12-05T09:00:03+09:00", split(700, 300));
        OffsetDateTime accepted = OffsetDateTime.parse("2026-12-06T09:00:00+09:00");
        rows.addRefund("F2", "P1", "PROCESSING", accepted, null, split(500, 0));
        rows.addRefund("F3", "P1", "FAILED", accepted, null, split(400, 0));

        PageSlice<ListedPaymentResult, String> page = list(mine().build());

        assertThat(ids(page)).containsExactly("P2", "P1");
        assertThat(page.nextKey()).isNull();
        ListedPaymentResult arrears = page.items().get(0);
        assertThat(arrears.getSourceType()).isEqualTo("ARREARS_PAYMENT");
        assertThat(arrears.getSourceId()).isEqualTo("S-P2");
        assertThat(arrears.getTenantId()).isEqualTo("002");
        assertThat(arrears.getItems())
                .extracting(
                        ListedPaymentResult.Item::getPaymentItemId,
                        ListedPaymentResult.Item::getItemType,
                        ListedPaymentResult.Item::getSourceItemId,
                        ListedPaymentResult.Item::getAmount)
                .containsExactly(tuple("P2-1", "ARREARS", "A-P2-1", 3000), tuple("P2-2", "ARREARS", "A-P2-2", 1000));
        assertThat(arrears.getRefunds()).isEmpty();

        ListedPaymentResult pass = page.items().get(1);
        assertThat(pass.getAmount()).isEqualTo(3000);
        assertThat(pass.getCardAmount()).isEqualTo(2100);
        assertThat(pass.getMileageAmount()).isEqualTo(900);
        assertThat(pass.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(pass.isMock()).isTrue();
        assertThat(pass.getCreatedAt()).isEqualTo("2026-12-01T10:00:00+09:00");
        assertThat(pass.getClosedAt()).isEqualTo("2026-12-01T10:01:00+09:00");
        // 상품 이름과 정밀도는 기존 서비스 결제에만 있다
        assertThat(pass.getProductName()).isNull();
        assertThat(pass.getLegacyMethod()).isNull();
        assertThat(pass.getMethodType()).isNull();
        assertThat(pass.getClosedAtPrecision()).isNull();
        assertThat(pass.getRefunds())
                .extracting(ListedPaymentResult.Refund::getRefundId, ListedPaymentResult.Refund::getStatus)
                .containsExactly(tuple("F3", "FAILED"), tuple("F2", "PROCESSING"), tuple("F1", "COMPLETED"));
        ListedPaymentResult.Refund completed = pass.getRefunds().get(2);
        assertThat(completed.getPaymentItemId()).isEqualTo("P1-1");
        assertThat(completed.getAmount()).isEqualTo(1000);
        assertThat(completed.getCardCancelAmount()).isEqualTo(700);
        assertThat(completed.getMileageRestoreAmount()).isEqualTo(300);
        assertThat(completed.isMock()).isTrue();
        assertThat(completed.getAcceptedAt()).isEqualTo("2026-12-05T09:00:00+09:00");
        assertThat(completed.getCompletedAt()).isEqualTo("2026-12-05T09:00:03+09:00");
        assertThat(completed.getCompletedAtPrecision()).isNull();
    }

    @Test
    @DisplayName("F-PAY-03 화면 표시 결제 대기를 포함한 모든 상태를 답하고, 카드로 낸 금액이 있을 때만 모의 거래다")
    void listsEveryStatus() {
        OffsetDateTime at = OffsetDateTime.parse("2026-12-10T10:00:00+09:00");
        rows.addPayment("P1", "001", "PENDING", at, null, split(1000, 0));
        rows.addPayment("P2", "001", "APPROVING", at, null, split(1000, 0));
        rows.addPayment("P3", "001", "SUCCEEDED", at, at, split(0, 1000));
        rows.addPayment("P4", "001", "FAILED", at, at, split(1000, 0));
        rows.addPayment("P5", "001", "CANCELED", at, at, split(1000, 0));
        rows.addPayment("P6", "001", "EXPIRED", at, at, split(1000, 0));
        rows.addRefund("F1", "P3", "COMPLETED", at, at, split(0, 1000));

        List<ListedPaymentResult> listed = list(mine().build()).items();

        assertThat(listed)
                .extracting(
                        ListedPaymentResult::getPaymentId, ListedPaymentResult::getStatus, ListedPaymentResult::isMock)
                .containsExactly(
                        tuple("P6", "EXPIRED", true),
                        tuple("P5", "CANCELED", true),
                        tuple("P4", "FAILED", true),
                        tuple("P3", "SUCCEEDED", false),
                        tuple("P2", "APPROVING", true),
                        tuple("P1", "PENDING", true));
        assertThat(listed.get(3).getRefunds())
                .singleElement()
                .satisfies(refund -> assertThat(refund.isMock()).isFalse());
        assertThat(listed.get(5).getClosedAt()).isNull();
    }

    @Test
    @DisplayName("D-PAY-29 기존 서비스 결제는 결제 시각의 자리에 섞고, 알 수 없는 값은 0이 아니라 비운다")
    void mixesMigrated() {
        rows.addSucceeded("P1", "001", "2026-12-01T10:01:00+09:00", split(1000, 0));
        rows.addSucceeded("P2", "001", "2026-12-03T10:01:00+09:00", split(1000, 0));
        String old =
                save(refunded("R1", "2026-12-02T02:05:15+09:00", "2026-12-04").build());

        List<ListedPaymentResult> listed = list(mine().build()).items();

        assertThat(listed).extracting(ListedPaymentResult::getPaymentId).containsExactly("P2", old, "P1");
        ListedPaymentResult migrated = listed.get(1);
        assertThat(migrated.getSourceType()).isEqualTo("MIGRATED");
        assertThat(migrated.getSourceId()).isNull();
        assertThat(migrated.getProductName()).isEqualTo("정기권 365일(2시간)");
        assertThat(migrated.getTenantId()).isEqualTo("001");
        assertThat(migrated.getAmount()).isEqualTo(40000);
        assertThat(migrated.getCardAmount()).isNull();
        assertThat(migrated.getMileageAmount()).isNull();
        assertThat(migrated.getLegacyMethod()).isEqualTo("신용카드");
        assertThat(migrated.getMethodType()).isEqualTo("CARD");
        assertThat(migrated.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(migrated.isMock()).isFalse();
        assertThat(migrated.getCreatedAt()).isEqualTo("2026-12-02T02:05:15+09:00");
        assertThat(migrated.getClosedAt()).isEqualTo("2026-12-02T02:05:15+09:00");
        assertThat(migrated.getClosedAtPrecision()).isEqualTo("SECOND");
        assertThat(migrated.getItems()).isEmpty();
        assertThat(migrated.getRefunds()).singleElement().satisfies(refund -> {
            assertThat(refund.getRefundId()).isNull();
            assertThat(refund.getPaymentItemId()).isNull();
            assertThat(refund.getAmount()).isEqualTo(10000);
            assertThat(refund.getCardCancelAmount()).isNull();
            assertThat(refund.getMileageRestoreAmount()).isNull();
            assertThat(refund.getStatus()).isEqualTo("COMPLETED");
            assertThat(refund.isMock()).isFalse();
            assertThat(refund.getAcceptedAt()).isEqualTo("2026-12-04T00:00:00+09:00");
            assertThat(refund.getCompletedAt()).isEqualTo("2026-12-04T00:00:00+09:00");
            assertThat(refund.getCompletedAtPrecision()).isEqualTo("DATE");
        });
    }

    @Test
    @DisplayName("D-PAY-29 환불하지 않은 기존 서비스 결제의 환불은 빈 목록이다")
    void answersNoRefund() {
        save(migrated("R1", "2026-12-02T02:05:15+09:00").build());

        assertThat(list(mine().build()).items())
                .singleElement()
                .satisfies(payment -> assertThat(payment.getRefunds()).isEmpty());
    }

    @Test
    @DisplayName("API-PAY-03 나눠 받아도 두 종류가 섞인 목록이 빠지거나 겹치지 않는다. 시각이 같으면 결제 번호의 내림차순이다")
    void pagesThroughBothKinds() {
        String same = "2026-12-02T10:00:00+09:00";
        for (String number : List.of("0", "8", "z")) {
            add(number, "001", "U1", same);
        }
        List<String> expected = new ArrayList<>(List.of("0", "8", "z"));
        for (int number = 1; number <= 4; number++) {
            expected.add(save(migrated("R" + number, same).build()));
        }
        expected.sort((left, right) -> right.compareTo(left));
        add("최신", "001", "U1", "2026-12-02T10:00:00.000001+09:00");
        expected.addFirst("최신");
        expected.add(save(migrated("R9", "2026-12-02T09:59:59.999999+09:00").build()));

        for (int size = 1; size <= 10; size++) {
            List<String> all = new ArrayList<>();
            @Nullable String cursor = null;
            do {
                PageSlice<ListedPaymentResult, String> page =
                        list(mine().size(size).cursor(cursor).build());
                assertThat(page.size()).isEqualTo(size);
                all.addAll(ids(page));
                cursor = page.nextKey();
            } while (cursor != null);

            assertThat(all).as("한 번에 %d건", size).isEqualTo(expected);
        }
    }

    @Test
    @DisplayName("R-PAY-05 다른 회원의 결제와 기존 서비스 결제는 보이지 않는다")
    void hidesOthers() {
        add("P1", "001", "U1", "2026-12-01T10:00:00+09:00");
        add("P2", "001", "U2", "2026-12-02T10:00:00+09:00");
        String mine = save(migrated("R1", "2026-12-03T10:00:00+09:00").build());
        String others =
                save(migrated("R2", "2026-12-04T10:00:00+09:00").userId("U2").build());

        assertThat(ids(list(mine().build()))).containsExactly(mine, "P1");
        assertThat(ids(list(mine().userId("U2").build()))).containsExactly(others, "P2");
        assertThat(ids(list(mine().userId("U3").build()))).isEmpty();
    }

    @Test
    @DisplayName("F-PAY-03 입력 기간을 넣지 않으면 한국 날짜로 3개월 전부터 오늘까지다")
    void defaultsToThreeMonths() {
        add("P1", "001", "U1", "2026-09-18T23:59:59+09:00");
        add("P2", "001", "U1", "2026-09-19T00:00:00+09:00");
        String old = save(migrated("R1", "2026-09-18T23:59:59+09:00").build());
        String recent = save(migrated("R2", "2026-09-19T00:00:01+09:00").build());

        assertThat(ids(list(mine().from(null).to(null).build()))).containsExactly(recent, "P2");
        assertThat(ids(list(mine().from("2026-09-18").to(null).build())))
                .containsExactlyInAnyOrder(recent, "P2", "P1", old);
        assertThat(ids(list(mine().from(null).to("2026-09-19").build()))).containsExactly(recent, "P2");
    }

    @Test
    @DisplayName("D-PAY-29 기간은 모두타 결제의 생성 시각과 기존 서비스 결제의 결제 시각으로 거르고 12개월을 넘게 골라도 된다")
    void filtersByPeriod() {
        String first = save(migrated("R1", "2022-01-01T00:00:00+09:00").build());
        String before = save(migrated("R2", "2021-12-31T23:59:59+09:00").build());
        String last = save(migrated("R3", "2026-12-10T23:59:59+09:00").build());
        save(migrated("R4", "2026-12-11T00:00:00+09:00").build());
        rows.addSucceeded("P1", "001", "2026-12-11T00:00:30+09:00", split(1000, 0));
        add("P2", "001", "U1", "2026-12-11T00:00:00+09:00");

        List<String> listed =
                ids(list(mine().from("2022-01-01").to("2026-12-10").build()));

        assertThat(listed).containsExactlyInAnyOrder(last, "P1", first).doesNotContain(before);
    }

    @Test
    @DisplayName("API-PAY-03 날짜의 형식이 틀리거나 시작일이 종료일보다 늦으면 거절한다")
    void rejectsWrongPeriod() {
        rejected(mine().from("").build(), PaymentErrorCode.PAY_PERIOD_INVALID);
        rejected(mine().to("2026/12/19").build(), PaymentErrorCode.PAY_PERIOD_INVALID);
        rejected(mine().from("2026-12-19").to("2026-12-18").build(), PaymentErrorCode.PAY_PERIOD_INVALID);
        rejected(mine().from("2026-12-20").to(null).build(), PaymentErrorCode.PAY_PERIOD_INVALID);
    }

    @Test
    @DisplayName("API-PAY-03 다른 회원의 커서이거나 기간을 바꿨으면 거절한다")
    void rejectsForeignCursor() {
        add("P1", "001", "U1", "2026-12-01T10:00:00+09:00");
        add("P2", "001", "U1", "2026-12-02T10:00:00+09:00");
        String cursor = Objects.requireNonNull(list(mine().size(1).build()).nextKey());

        for (ListMyPaymentsCommand command : List.of(
                mine().cursor(cursor).userId("U2").build(),
                mine().cursor(cursor).from("2026-12-02").build(),
                mine().cursor(cursor).to("2026-12-30").build(),
                mine().cursor(cursor).to(null).build(),
                mine().cursor("abc").build())) {
            rejected(command, PaymentErrorCode.PAY_CURSOR_INVALID);
        }
    }

    @Test
    @DisplayName("API-PAY-03 기간을 넣지 않고 받은 커서는 자정이 지나도 처음 요청의 시작일까지 이어 받는다")
    void continuesAfterMidnight() {
        add("P1", "001", "U1", "2026-09-18T23:59:59+09:00");
        add("P2", "001", "U1", "2026-09-19T00:00:00+09:00");
        String old = save(migrated("R1", "2026-09-19T00:00:01+09:00").build());
        add("P3", "001", "U1", "2026-12-02T10:00:00+09:00");
        ListMyPaymentsCommand.ListMyPaymentsCommandBuilder recent =
                mine().from(null).to(null).size(1);

        PageSlice<ListedPaymentResult, String> first = list(recent.build());
        clock.advance(Duration.ofDays(1));
        PageSlice<ListedPaymentResult, String> second =
                list(recent.cursor(first.nextKey()).build());
        PageSlice<ListedPaymentResult, String> third =
                list(recent.cursor(second.nextKey()).build());

        assertThat(ids(first)).containsExactly("P3");
        assertThat(ids(second)).containsExactly(old);
        assertThat(ids(third)).containsExactly("P2");
        assertThat(third.nextKey()).isNull();
    }

    @Test
    @DisplayName("API-PAY-03 종료일만 넣고 받은 커서는 자정이 지나 기본 시작일이 종료일보다 늦어져도 이어 받는다")
    void continuesWhenDefaultStartPassesEnd() {
        add("P1", "001", "U1", "2026-09-19T10:00:00+09:00");
        add("P2", "001", "U1", "2026-09-19T11:00:00+09:00");
        ListMyPaymentsCommand.ListMyPaymentsCommandBuilder firstDay =
                mine().from(null).to("2026-09-19").size(1);
        String cursor = list(firstDay.build()).nextKey();
        clock.advance(Duration.ofDays(1));

        assertThat(ids(list(firstDay.cursor(cursor).build()))).containsExactly("P1");
    }

    private void add(String paymentId, String tenantId, String userId, String createdAt) {
        rows.addPayment(paymentId, tenantId, "PENDING", OffsetDateTime.parse(createdAt), null, split(1000, 0));
        jdbc.sql("UPDATE payment SET user_id = :userId WHERE payment_id = :paymentId")
                .param("userId", userId)
                .param("paymentId", paymentId)
                .update();
    }

    /** 저장하고 결제 번호를 돌려준다. */
    private String save(SaveMigratedPaymentCommand command) {
        return Objects.requireNonNull(saveMigratedPayment.execute(command).saved())
                .getPaymentId();
    }

    private static ListMyPaymentsCommand.ListMyPaymentsCommandBuilder mine() {
        return ListMyPaymentsCommand.builder()
                .userId("U1")
                .from("2026-12-01")
                .to("2026-12-31")
                .size(20);
    }

    private PageSlice<ListedPaymentResult, String> list(ListMyPaymentsCommand command) {
        return listMyPayments.execute(command);
    }

    private static List<String> ids(PageSlice<ListedPaymentResult, String> page) {
        return page.items().stream().map(ListedPaymentResult::getPaymentId).toList();
    }

    private void rejected(ListMyPaymentsCommand command, PaymentErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> list(command))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
