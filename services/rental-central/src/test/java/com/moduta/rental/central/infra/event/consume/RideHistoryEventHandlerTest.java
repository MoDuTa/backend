package com.moduta.rental.central.infra.event.consume;

import static com.moduta.rental.central.CentralFixture.REQUEST;
import static com.moduta.rental.central.CentralFixture.REQUESTED_AT;
import static com.moduta.rental.central.CentralFixture.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.CentralTest;
import com.moduta.rental.central.application.withdrawal.ConfirmWithdrawal;
import com.moduta.rental.central.application.withdrawal.LockWithdrawal;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalCommand;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

@CentralTest
class RideHistoryEventHandlerTest {

    private static final String RIDE = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String MIGRATED = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632610";
    private static final String RETURN_STATION = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102";

    /** API 명세서 4.3의 예시 */
    private static final String RIDE_ENDED = """
            {"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040",
             "bikeNo":"001-000123","startedAt":"2026-12-19T14:00:12+09:00",
             "rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101","dueAt":"2026-12-19T15:00:12+09:00",
             "endedAt":"2026-12-19T15:20:40+09:00","returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
             "endReason":"RETURNED","isLateReturn":true,"isNoCharge":false,"isCorrection":false}""";

    /** 도난 전환으로 끝난 같은 대여 */
    private static final String THEFT_ENDED = """
            {"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040",
             "bikeNo":"001-000123","startedAt":"2026-12-19T14:00:12+09:00",
             "rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101","dueAt":"2026-12-19T15:00:12+09:00",
             "endedAt":"2026-12-20T15:00:12+09:00","returnStationId":null,
             "endReason":"THEFT_CONVERTED","isLateReturn":true,"isNoCharge":false,"isCorrection":false}""";

    /** API 명세서 4.2의 예시 */
    private static final String FEE_CONFIRMED = """
            {"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
             "rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
             "userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","passId":"0193d4e7-1da0-7fa4-a501-f4c7b1632010",
             "feeRevision":1,"amount":1000,"endReason":"RETURNED","startedAt":"2026-12-19T14:00:12+09:00",
             "endedAt":"2026-12-19T15:20:40+09:00","returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
             "isNoCharge":false,"correctionCause":null,"policyVersion":"0193d4e7-1da0-7fa4-a501-f4c7b1632070"}""";

    /** Billing API 명세서 4.1의 필드 */
    private static final String CHARGE_APPLIED = """
            {"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","revision":1,
             "userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","result":"APPLIED","amount":1000,
             "processedAt":"2026-12-19T15:20:46+09:00"}""";

    /** API 명세서 4.11의 예시 */
    private static final String MIGRATED_SAVED = """
            {"historyId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632610","userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040",
             "bikeNo":"001-000123","rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
             "returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","startedAt":"2025-11-02T09:00:00+09:00",
             "endedAt":"2025-11-02T09:40:00+09:00","endReason":"RETURNED","legacyFee":1000,"legacyFeeUnit":"KRW"}""";

    @Autowired
    RideEndedHandler endedHandler;

    @Autowired
    FeeConfirmedHandler feeHandler;

    @Autowired
    ChargeProcessedHandler chargeHandler;

    @Autowired
    MigratedRideSavedHandler migratedHandler;

    @Autowired
    LockWithdrawal lockWithdrawal;

    @Autowired
    ConfirmWithdrawal confirmWithdrawal;

    @Autowired
    CentralFixture fixture;

    @Test
    @DisplayName("F-RNT-34 1단계 대여 종료로 요금 미확정인 내역 한 건을 만들고, 2단계 요금 확정으로 요금을 채운다")
    void recordsRide() {
        endedHandler.handle(ended(RIDE_ENDED));

        assertThat(fixture.ride(RIDE))
                .containsEntry("tenant_id", "001")
                .containsEntry("user_id", USER)
                .containsEntry("bike_no", "001-000123")
                .containsEntry("started_at", time("2026-12-19T14:00:12+09:00"))
                .containsEntry("due_at", time("2026-12-19T15:00:12+09:00"))
                .containsEntry("ended_at", time("2026-12-19T15:20:40+09:00"))
                .containsEntry("return_station_id", RETURN_STATION)
                .containsEntry("end_reason", "RETURNED")
                .containsEntry("is_end_received", true)
                .containsEntry("fee_revision", null)
                .containsEntry("unlinked_at", null);

        feeHandler.handle(fee(FEE_CONFIRMED));
        assertThat(fixture.ride(RIDE)).containsEntry("fee_revision", 1).containsEntry("fee_amount", 1000);
    }

    @Test
    @DisplayName("F-RNT-34 E1 같은 대여 종료가 다시 오거나 정정 표시를 붙여 와도 내역을 바꾸지 않는다")
    void ignoresRepeatedEnd() {
        endedHandler.handle(ended(THEFT_ENDED));

        endedHandler.handle(ended(THEFT_ENDED));
        endedHandler.handle(ended(RIDE_ENDED.replace("\"isCorrection\":false", "\"isCorrection\":true")));

        assertThat(fixture.count("ride_history")).isOne();
        assertThat(fixture.ride(RIDE)).containsEntry("end_reason", "THEFT_CONVERTED");
    }

    @Test
    @DisplayName("F-RNT-34 E1 정정 표시가 있는 대여 종료가 먼저 와도 내역을 만들지 않고, 뒤에 온 최초 종료로 만든다(D-RNT-102)")
    void ignoresCorrectionBeforeEnd() {
        endedHandler.handle(ended(RIDE_ENDED.replace("\"isCorrection\":false", "\"isCorrection\":true")));
        assertThat(fixture.count("ride_history")).isZero();

        endedHandler.handle(ended(THEFT_ENDED));
        assertThat(fixture.ride(RIDE)).containsEntry("end_reason", "THEFT_CONVERTED");

        // 바뀐 종료 내용은 정정한 요금과 함께 온다
        feeHandler.handle(fee(FEE_CONFIRMED.replace("\"feeRevision\":1", "\"feeRevision\":2")));
        assertThat(fixture.ride(RIDE)).containsEntry("end_reason", "RETURNED").containsEntry("fee_revision", 2);
    }

    @Test
    @DisplayName("F-RNT-34 2단계 더 큰 차수만 요금과 종료 내용을 바꾼다")
    void appliesNewerFeeOnly() {
        endedHandler.handle(ended(THEFT_ENDED));

        feeHandler.handle(fee(FEE_CONFIRMED.replace("\"feeRevision\":1", "\"feeRevision\":2")));
        feeHandler.handle(fee(FEE_CONFIRMED.replace("\"amount\":1000", "\"amount\":50000")));

        assertThat(fixture.ride(RIDE))
                .containsEntry("fee_revision", 2)
                .containsEntry("fee_amount", 1000)
                .containsEntry("end_reason", "RETURNED")
                .containsEntry("ended_at", time("2026-12-19T15:20:40+09:00"))
                .containsEntry("return_station_id", RETURN_STATION);
    }

    @Test
    @DisplayName("F-RNT-34 E2 요금 확정이 먼저 오면 요금만 적어 두고, 뒤에 온 대여 종료와 합치면서 더 새로운 종료 내용을 지킨다")
    void mergesFeeBeforeEnd() {
        feeHandler.handle(fee(FEE_CONFIRMED.replace("\"feeRevision\":1", "\"feeRevision\":2")));
        assertThat(fixture.ride(RIDE)).containsEntry("is_end_received", false).containsEntry("user_id", null);

        endedHandler.handle(ended(THEFT_ENDED));

        assertThat(fixture.count("ride_history")).isOne();
        assertThat(fixture.ride(RIDE))
                .containsEntry("is_end_received", true)
                .containsEntry("user_id", USER)
                .containsEntry("started_at", time("2026-12-19T14:00:12+09:00"))
                .containsEntry("end_reason", "RETURNED")
                .containsEntry("ended_at", time("2026-12-19T15:20:40+09:00"))
                .containsEntry("return_station_id", RETURN_STATION)
                .containsEntry("fee_revision", 2);
    }

    @Test
    @DisplayName("F-RNT-34 3단계 이관 대여를 차수 없는 요금과 함께 한 건으로 넣고, 다시 와도 하나다")
    void recordsMigratedRide() {
        migratedHandler.handle(EventEnvelopes.of("EV-RNT-12", "001", MIGRATED_SAVED));
        migratedHandler.handle(EventEnvelopes.of("EV-RNT-12", "001", MIGRATED_SAVED));

        assertThat(fixture.count("ride_history")).isOne();
        assertThat(fixture.ride(MIGRATED))
                .containsEntry("user_id", USER)
                .containsEntry("is_end_received", true)
                .containsEntry("fee_amount", 1000)
                .containsEntry("fee_revision", null)
                .containsEntry("legacy_fee_unit", "KRW")
                .containsEntry("due_at", null);
    }

    @Test
    @DisplayName("F-RNT-34 3단계 원본에 요금이 없는 이관 대여도 넣는다")
    void recordsMigratedRideWithoutFee() {
        migratedHandler.handle(EventEnvelopes.of(
                "EV-RNT-12",
                "001",
                MIGRATED_SAVED.replace(
                        "\"legacyFee\":1000,\"legacyFeeUnit\":\"KRW\"", "\"legacyFee\":null,\"legacyFeeUnit\":null")));

        assertThat(fixture.ride(MIGRATED)).containsEntry("fee_amount", null).containsEntry("legacy_fee_unit", null);
    }

    @Test
    @DisplayName("F-RNT-34 E3 탈퇴 확정 뒤에 온 대여 종료는 회원 번호 없이 남기고, 이관 대여는 넣지 않고, 요금은 값만 바꾼다")
    void keepsWithdrawnMemberUnlinked() {
        withdraw();

        endedHandler.handle(ended(RIDE_ENDED));
        migratedHandler.handle(EventEnvelopes.of("EV-RNT-12", "001", MIGRATED_SAVED));
        feeHandler.handle(fee(FEE_CONFIRMED));

        assertThat(fixture.count("ride_history")).isOne();
        assertThat(fixture.ride(RIDE))
                .containsEntry("user_id", null)
                .containsEntry("is_end_received", true)
                .containsEntry("fee_amount", 1000)
                .doesNotContainEntry("unlinked_at", null);
    }

    @Test
    @DisplayName("F-RNT-34 E3 탈퇴 확정 전에 요금만 온 대여도, 뒤에 온 대여 종료를 회원 번호 없이 합친다")
    void unlinksFeeOnlyRide() {
        feeHandler.handle(fee(FEE_CONFIRMED));
        // 요금이 반영되기 전에는 탈퇴를 잠그지 못한다(F-RNT-27 E1)
        chargeHandler.handle(EventEnvelopes.of("EV-BIL-01", "001", CHARGE_APPLIED));
        withdraw();

        endedHandler.handle(ended(RIDE_ENDED));

        assertThat(fixture.ride(RIDE)).containsEntry("user_id", null).doesNotContainEntry("unlinked_at", null);
    }

    @Test
    @DisplayName("D-RNT-184 회원 번호가 비어 온 요금 확정도 반영한다")
    void appliesFeeWithoutUser() {
        endedHandler.handle(ended(RIDE_ENDED));

        feeHandler.handle(fee(FEE_CONFIRMED.replace("\"userId\":\"" + USER + "\"", "\"userId\":null")));

        assertThat(fixture.ride(RIDE)).containsEntry("fee_revision", 1).containsEntry("user_id", USER);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "rentalId",
                "userId",
                "bikeNo",
                "rentStationId",
                "startedAt",
                "dueAt",
                "endedAt",
                "endReason",
                "isCorrection"
            })
    @DisplayName("EV-RNT-03 필수값이 없으면 다시 시도하지 않고 실패 토픽으로 보낸다")
    void rejectsMissingField(String field) {
        assertUnreadable(() -> endedHandler.handle(ended(RIDE_ENDED.replace("\"" + field + "\"", "\"unknown\""))));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "historyId",
                "userId",
                "bikeNo",
                "rentStationId",
                "returnStationId",
                "startedAt",
                "endedAt",
                "endReason"
            })
    @DisplayName("EV-RNT-12 필수값이 없으면 다시 시도하지 않고 실패 토픽으로 보낸다")
    void rejectsMissingFieldOfMigratedRide(String field) {
        String payload = MIGRATED_SAVED.replace("\"" + field + "\"", "\"unknown\"");

        assertUnreadable(() -> migratedHandler.handle(EventEnvelopes.of("EV-RNT-12", "001", payload)));
        assertThat(fixture.count("ride_history")).isZero();
    }

    @Test
    @DisplayName("EV-RNT-02·03·12 봉투와 번호의 지자체가 다르거나 값이 범위를 벗어나면 저장하지 않는다")
    void rejectsBrokenContract() {
        assertUnreadable(() -> endedHandler.handle(EventEnvelopes.of("EV-RNT-03", "002", RIDE_ENDED)));
        assertUnreadable(() -> feeHandler.handle(EventEnvelopes.of("EV-RNT-02", "002", FEE_CONFIRMED)));
        assertUnreadable(() -> migratedHandler.handle(EventEnvelopes.of("EV-RNT-12", "002", MIGRATED_SAVED)));
        assertUnreadable(() -> feeHandler.handle(fee(FEE_CONFIRMED.replace("\"feeRevision\":1", "\"feeRevision\":0"))));
        assertUnreadable(() -> feeHandler.handle(fee(FEE_CONFIRMED.replace("\"amount\":1000", "\"amount\":-1"))));
        assertUnreadable(() -> feeHandler.handle(fee(FEE_CONFIRMED.replace("\"RETURNED\"", "\"UNKNOWN\""))));

        assertThat(fixture.count("ride_history")).isZero();
    }

    private static void assertUnreadable(Runnable handle) {
        assertThatExceptionOfType(UnreadableEventException.class).isThrownBy(handle::run);
    }

    private static EventEnvelope ended(String payload) {
        return EventEnvelopes.of("EV-RNT-03", "001", payload);
    }

    private static EventEnvelope fee(String payload) {
        return EventEnvelopes.of("EV-RNT-02", "001", payload);
    }

    private static Timestamp time(String text) {
        return Timestamp.from(OffsetDateTime.parse(text).toInstant());
    }

    private void withdraw() {
        lockWithdrawal.execute(LockWithdrawalCommand.builder()
                .userId(USER)
                .withdrawalRequestId(REQUEST)
                .requestedAt(REQUESTED_AT)
                .build());
        confirmWithdrawal.execute(USER, REQUEST, REQUESTED_AT.plusMinutes(1));
    }
}
