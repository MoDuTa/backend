package com.moduta.payment.application;

import static com.moduta.payment.TransactionRows.split;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.TransactionRows;
import com.moduta.payment.application.payment.ListMyPayments;
import com.moduta.payment.application.payment.ListTenantPayments;
import com.moduta.payment.application.payment.dto.ListMyPaymentsCommand;
import com.moduta.payment.application.payment.dto.ListTenantPaymentsCommand;
import com.moduta.payment.application.reconciliation.ListDailyRefunds;
import com.moduta.payment.application.reconciliation.ListMonthlyRecords;
import com.moduta.payment.application.reconciliation.dto.ListDailyRefundsCommand;
import com.moduta.payment.application.reconciliation.dto.ListMonthlyRecordsCommand;
import com.moduta.payment.application.reconciliation.dto.RecordType;
import com.moduta.payment.application.refund.ListTenantRefunds;
import com.moduta.payment.application.refund.dto.ListTenantRefundsCommand;
import com.moduta.payment.domain.PaymentErrorCode;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 커서는 서명하지 않아, 조회 조건은 맞지만 이어 받을 자리가 빠진 값이 올 수 있다. */
@PaymentTest
class IncompleteCursorTest {

    private static final String DATE = "2026-12-02";

    @Autowired
    ListMyPayments listMyPayments;

    @Autowired
    ListTenantPayments listTenantPayments;

    @Autowired
    ListTenantRefunds listTenantRefunds;

    @Autowired
    ListMonthlyRecords listMonthlyRecords;

    @Autowired
    ListDailyRefunds listDailyRefunds;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @BeforeEach
    void setUp() {
        TransactionRows rows = new TransactionRows(jdbc);
        for (int number = 1; number <= 2; number++) {
            rows.addSucceeded("P" + number, "001", DATE + "T10:01:00+09:00", split(1000, 1000));
            rows.addCompletedRefund("F" + number, "P" + number, DATE + "T11:00:00+09:00", split(0, 1000));
        }
    }

    @Test
    @DisplayName("API-PAY-03·04·05·12·14 커서의 시각이나 번호가 없거나 비어 있으면 PAY_CURSOR_INVALID로 거절한다")
    void rejectsIncompleteCursor() {
        Map<String, Consumer<ObjectNode>> broken = new LinkedHashMap<>();
        broken.put("시각 없음", key -> key.remove("at"));
        broken.put("시각 null", key -> key.putNull("at"));
        broken.put("번호 없음", key -> key.remove("id"));
        broken.put("번호 null", key -> key.putNull("id"));
        broken.put("번호 빈 값", key -> key.put("id", ""));
        broken.put("번호 공백", key -> key.put("id", " "));
        broken.put("모두 없음", ObjectNode::removeAll);

        lists().forEach((api, list) -> {
            String cursor = Objects.requireNonNull(list.apply(null).nextKey());
            assertThat(list.apply(rewrite(cursor, key -> {})).items()).as(api).hasSize(1);
            broken.forEach((name, change) -> assertThatExceptionOfType(BusinessException.class)
                    .as("%s %s", api, name)
                    .isThrownBy(() -> list.apply(rewrite(cursor, change)))
                    .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.PAY_CURSOR_INVALID)));
        });
    }

    @Test
    @DisplayName("API-PAY-03 커서에 처음 요청의 기간이 없거나 시작이나 끝이 비어 있으면 PAY_CURSOR_INVALID로 거절한다")
    void rejectsCursorWithoutPeriod() {
        Function<@Nullable String, PageSlice<?, String>> list = Objects.requireNonNull(lists().get("API-PAY-03"));
        String cursor = Objects.requireNonNull(list.apply(null).nextKey());
        Map<String, Consumer<ObjectNode>> broken = new LinkedHashMap<>();
        broken.put("기간 없음", key -> key.remove("period"));
        broken.put("기간 null", key -> key.putNull("period"));
        broken.put("시작 없음", key -> ((ObjectNode) key.get("period")).remove("from"));
        broken.put("끝 null", key -> ((ObjectNode) key.get("period")).putNull("until"));
        broken.put("자리 없음", key -> key.remove("position"));

        broken.forEach((name, change) -> assertThatExceptionOfType(BusinessException.class)
                .as(name)
                .isThrownBy(() -> list.apply(rewriteKey(cursor, change)))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.PAY_CURSOR_INVALID)));
    }

    /** 한 건씩 받는 목록. 첫 쪽은 커서가 없다. */
    private Map<String, Function<@Nullable String, PageSlice<?, String>>> lists() {
        Map<String, Function<@Nullable String, PageSlice<?, String>>> lists = new LinkedHashMap<>();
        lists.put(
                "API-PAY-03",
                cursor -> listMyPayments.execute(ListMyPaymentsCommand.builder()
                        .userId("U1")
                        .cursor(cursor)
                        .size(1)
                        .build()));
        lists.put(
                "API-PAY-04",
                cursor -> listTenantPayments.execute(ListTenantPaymentsCommand.builder()
                        .tenantId("001")
                        .from(DATE)
                        .to(DATE)
                        .cursor(cursor)
                        .size(1)
                        .build()));
        lists.put(
                "API-PAY-05",
                cursor -> listTenantRefunds.execute(ListTenantRefundsCommand.builder()
                        .tenantId("001")
                        .from(DATE)
                        .to(DATE)
                        .cursor(cursor)
                        .size(1)
                        .build()));
        for (RecordType type : RecordType.values()) {
            lists.put(
                    "API-PAY-12 " + type,
                    cursor -> listMonthlyRecords.execute(ListMonthlyRecordsCommand.builder()
                            .tenantId("001")
                            .month("2026-12")
                            .recordType(type)
                            .cursor(cursor)
                            .size(1)
                            .build()));
        }
        lists.put(
                "API-PAY-14",
                cursor -> listDailyRefunds.execute(ListDailyRefundsCommand.builder()
                        .tenantId("001")
                        .date(DATE)
                        .cursor(cursor)
                        .size(1)
                        .build()));
        return lists;
    }

    /** 이어 받을 자리를 바꾼다. API-PAY-03은 기간과 함께 담아 자리가 한 단계 안에 있다. */
    private String rewrite(String cursor, Consumer<ObjectNode> change) {
        return rewriteKey(cursor, key -> change.accept(key.has("position") ? (ObjectNode) key.get("position") : key));
    }

    private String rewriteKey(String cursor, Consumer<ObjectNode> change) {
        ObjectNode node = (ObjectNode) json.readTree(Base64.getUrlDecoder().decode(cursor));
        change.accept((ObjectNode) node.get("k"));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.writeValueAsBytes(node));
    }
}
