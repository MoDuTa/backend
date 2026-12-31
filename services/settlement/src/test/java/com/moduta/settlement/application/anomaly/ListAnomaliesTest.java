package com.moduta.settlement.application.anomaly;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static com.moduta.settlement.SettlementTestConfig.item;
import static com.moduta.settlement.SettlementTestConfig.payment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.application.anomaly.dto.AnomalyResult;
import com.moduta.settlement.application.anomaly.dto.ListAnomaliesCommand;
import com.moduta.settlement.application.collection.ReflectCollection;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.domain.SettlementErrorCode;
import com.moduta.settlement.domain.anomaly.AnomalyReason;
import com.moduta.settlement.domain.anomaly.AnomalyTarget;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@SettlementTest
class ListAnomaliesTest {

    @Autowired
    ListAnomalies listAnomalies;

    @Autowired
    ReflectCollection reflectCollection;

    @Autowired
    MovableClock clock;

    /** ITEM-1과 ITEM-2는 같은 시각에, ITEM-3은 1분 뒤에 격리한다. */
    @BeforeEach
    void isolate() {
        isolate("001", "PAY-1", "ITEM-1");
        isolate("001", "PAY-2", "ITEM-2");
        clock.advance(Duration.ofMinutes(1));
        isolate("002", "PAY-3", "ITEM-3");
    }

    @Test
    @DisplayName("F-SET-06 3단계 처음 격리한 시각의 최신순으로 받은 값과 함께 준다")
    void listsLatestFirst() {
        List<AnomalyResult> anomalies = list(command()).items();

        assertThat(anomalies).extracting(AnomalyResult::getTargetId).containsExactly("ITEM-3", "ITEM-2", "ITEM-1");
        AnomalyResult latest = anomalies.getFirst();
        assertThat(latest.getTargetType()).isEqualTo(AnomalyTarget.COLLECTION);
        assertThat(latest.getReason()).isEqualTo(AnomalyReason.INVALID_AMOUNT);
        assertThat(latest.getSettlementMonth()).isEqualTo(DECEMBER);
        assertThat(latest.getSource()).isEqualTo(RecordSource.EVENT);
        assertThat(latest.getSeenCount()).isEqualTo(1);
        assertThat(latest.getReceived().get("amount").asInt()).isEqualTo(3_000);
    }

    @Test
    @DisplayName("F-SET-06 3단계 같은 시각에 격리한 건이 있어도 나눠 받을 때 빠지거나 겹치지 않는다")
    void pages() {
        List<String> read = new ArrayList<>();
        String cursor = null;
        do {
            PageSlice<AnomalyResult, String> page = list(command().size(1).cursor(cursor));
            page.items().forEach(anomaly -> read.add(anomaly.getTargetId()));
            cursor = page.nextKey();
        } while (cursor != null);

        assertThat(read).containsExactly("ITEM-3", "ITEM-2", "ITEM-1");
    }

    @Test
    @DisplayName("F-SET-06 2단계 지자체, 정산월, 대상, 사유로 좁히고 맞는 것이 없으면 빈 목록을 준다")
    void filters() {
        assertThat(list(command().tenantId("002")).items()).hasSize(1);
        assertThat(list(command().settlementMonth("2026-12")).items()).hasSize(3);
        assertThat(list(command().settlementMonth("2026-11")).items()).isEmpty();
        assertThat(list(command().targetId("ITEM-1")).items()).hasSize(1);
        assertThat(list(command().targetType(AnomalyTarget.REFUND)).items()).isEmpty();
        assertThat(list(command().reason(AnomalyReason.OVER_LIMIT)).items()).isEmpty();
    }

    @Test
    @DisplayName("F-SET-06 E1 다른 조건에서 받은 커서를 거절한다")
    void rejectsForeignCursor() {
        String cursor = list(command().size(1)).nextKey();

        assertThatThrownBy(() -> list(command().size(1).tenantId("001").cursor(cursor)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        rejection ->
                                assertThat(rejection.getErrorCode()).isEqualTo(SettlementErrorCode.SET_INVALID_CURSOR));
    }

    private void isolate(String tenantId, String paymentId, String paymentItemId) {
        reflectCollection.execute(payment(paymentId, item(paymentItemId, 3_000, 2_100, 0))
                .tenantId(tenantId)
                .build());
    }

    private static ListAnomaliesCommand.ListAnomaliesCommandBuilder command() {
        return ListAnomaliesCommand.builder().size(50);
    }

    private PageSlice<AnomalyResult, String> list(ListAnomaliesCommand.ListAnomaliesCommandBuilder command) {
        return listAnomalies.execute(command.build());
    }
}
