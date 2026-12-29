package com.moduta.rental.regional.application.field;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.reason;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.field.dto.ApplyFieldFaultCommand;
import com.moduta.rental.regional.application.field.dto.ApplyFieldFaultResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class ApplyFieldFaultTest {

    @Autowired
    ApplyFieldFault applyFieldFault;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void register() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        fixture.setStock(STATION, 3, 1);
    }

    @Test
    @DisplayName("F-RNT-24 작업 중 고장 발견: 이용 상태는 그대로 두고 점검을 요청하며, 요청한 순간부터 재고에서 뺀다")
    void requestsInspection() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        ApplyFieldFaultResult result = applyFieldFault.execute(fault("S1", START.minusMinutes(5)));

        assertThat(result).isEqualTo(new ApplyFieldFaultResult("S1", null, 1L));
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", STATION);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.payload()).isEqualTo(json("""
                    {"bikeNo":"001-000001","reasonType":"FIELD_FAULT","action":"SET","setSeq":1,
                     "occurredAt":"2026-12-24T08:55:00+09:00"}
                    """));
                });
        assertThat(fixture.count("usage_restriction WHERE reason_type = 'FIELD_FAULT' AND status = 'ACTIVE'"
                        + " AND applied_seq = 0 AND next_send_at = '2026-12-24T09:10:00+09:00'"))
                .isOne();
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 2);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
        assertThat(fixture.count("external_request WHERE request_type = 'FIELD_FAULT' AND result_code = 'APPLIED'"))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNPLACED", "RIDING", "IN_TRANSIT", "IN_REPAIR", "UNRECOVERED"})
    @DisplayName("F-RNT-24 작업 중 고장 발견: 대기가 아닌 자전거도 받고 재고는 바꾸지 않는다")
    void acceptsAnyState(String status) {
        FieldSetup.place(fixture.jdbc(), status);

        assertThat(applyFieldFault.execute(fault("S1", START)).setSeq()).isEqualTo(1);

        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", status);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).isEmpty();
    }

    @Test
    @DisplayName("R-RNT-14 반영 전에 고장이 또 발견되면 순번을 올려 다시 요청하고 늦은 발견 시각을 담는다. 재고는 한 번만 줄이고 기다린 시간은 처음부터 센다")
    void raisesSeqWhilePending() {
        FieldSetup.place(fixture.jdbc(), "IDLE");
        applyFieldFault.execute(fault("S1", START.minusMinutes(5)));
        fixture.jdbc()
                .sql("UPDATE usage_restriction SET ops_alerted_at = requested_at")
                .update();
        clock.advance(Duration.ofMinutes(5));

        ApplyFieldFaultResult result = applyFieldFault.execute(fault("S2", START.minusMinutes(20)));

        assertThat(result.setSeq()).isEqualTo(2);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .extracting(event -> event.payload().get("setSeq").asLong())
                .containsExactly(1L, 2L);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .extracting(event -> event.payload().get("occurredAt").asString())
                .containsOnly("2026-12-24T08:55:00+09:00");
        assertThat(fixture.count("usage_restriction")).isOne();
        assertThat(fixture.count("usage_restriction WHERE set_seq = 2 AND requested_at = '2026-12-24T09:00:00+09:00'"
                        + " AND ops_alerted_at = requested_at AND next_send_at = '2026-12-24T09:15:00+09:00'"))
                .isOne();
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 2);
    }

    @Test
    @DisplayName("R-RNT-14 bike가 반영한 뒤 고장이 또 발견되면 새 순번으로 다시 기다린다. 앞 순번까지만 푼 정비로는 닫히지 않는다")
    void raisesSeqAfterApplied() {
        FieldSetup.place(fixture.jdbc(), "IN_REPAIR");
        applyFieldFault.execute(fault("S1", START.minusMinutes(5)));
        applyBikeChange.execute(bike(BIKE, 2, "INSPECTION", reason("FIELD_FAULT", null, 1, true)));
        clock.advance(Duration.ofHours(1));

        applyFieldFault.execute(fault("S2", START.minusMinutes(20)));
        applyBikeChange.execute(bike(BIKE, 3, "ACTIVE", reason("FIELD_FAULT", null, 1, false)));

        assertThat(fixture.count("usage_restriction WHERE set_seq = 2 AND applied_seq = 1 AND status = 'ACTIVE'"
                        + " AND occurred_at = '2026-12-24T08:40:00+09:00'"
                        + " AND requested_at = '2026-12-24T10:00:00+09:00' AND ops_alerted_at IS NULL"))
                .isOne();
    }

    @Test
    @DisplayName("F-RNT-24 E5 같은 스캔은 처음 순번을 돌려주고 다시 요청하지 않는다. 고장 내용이 다르면 거절한다")
    void returnsFirstResult() {
        FieldSetup.place(fixture.jdbc(), "IDLE");
        ApplyFieldFaultResult first = applyFieldFault.execute(fault("S1", START));
        applyFieldFault.execute(fault("S2", START));

        assertThat(applyFieldFault.execute(fault("S1", START))).isEqualTo(first);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(2);
        assertThatThrownBy(() -> applyFieldFault.execute(fault(BIKE, "S1", "체인 빠짐", START)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));
    }

    @Test
    @DisplayName("F-RNT-24 E1 다른 지자체의 자전거와 사본에 없는 자전거는 거절한다")
    void rejectsUnknownBike() {
        assertThat(applyFieldFault.execute(fault("002-000001", "S1", "펑크", START)))
                .isEqualTo(new ApplyFieldFaultResult("S1", RejectCode.NOT_TASK_BIKE, null));
        assertThat(applyFieldFault.execute(fault("001-000009", "S2", "펑크", START)))
                .isEqualTo(new ApplyFieldFaultResult("S2", RejectCode.BIKE_NOT_REGISTERED, null));
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
    }

    private static ApplyFieldFaultCommand fault(String scanId, OffsetDateTime foundAt) {
        return fault(BIKE, scanId, "뒷바퀴 펑크", foundAt);
    }

    private static ApplyFieldFaultCommand fault(String bikeNo, String scanId, String content, OffsetDateTime foundAt) {
        return ApplyFieldFaultCommand.builder()
                .bikeNo(bikeNo)
                .scanId(scanId)
                .faultContent(content)
                .foundAt(foundAt)
                .build();
    }
}
