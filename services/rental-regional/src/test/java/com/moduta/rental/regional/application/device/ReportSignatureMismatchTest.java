package com.moduta.rental.regional.application.device;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bikeWithoutKey;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.reason;
import static com.moduta.rental.regional.application.device.MismatchReports.report;
import static com.moduta.rental.regional.application.device.MismatchReports.signedBy;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.dto.ReportSignatureMismatchResult;
import com.moduta.rental.regional.application.field.ApplyRepairCompletion;
import com.moduta.rental.regional.application.field.FieldSetup;
import com.moduta.rental.regional.application.field.dto.ApplyRepairCompletionCommand;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.withdrawal.CleanWithdrawnUser;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import com.moduta.rental.regional.domain.device.RecheckResult;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rent.RentTicketRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** F-RNT-17. 09:00에 대여소에 대기 자전거가 한 대 있고, 같은 번호의 다른 키로 서명한 응답이 온다. */
@RentTest
class ReportSignatureMismatchTest {

    private static final String THIRD_USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632042";
    private static final String BIKE_2 = "001-000002";
    private static final String BIKE_3 = "001-000003";

    @Autowired
    ReportSignatureMismatch reportSignatureMismatch;

    @Autowired
    ApplyRepairCompletion applyRepairCompletion;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    CleanWithdrawnUser cleanWithdrawnUser;

    @Autowired
    RentTicketRepository tickets;

    @Autowired
    RentScenario rents;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    MismatchReports reports;
    TestDevice device;
    SignedText wrong;

    @BeforeEach
    void prepare() {
        reports = new MismatchReports(tickets);
        device = rents.prepare();
        wrong = signedBy(TestDevice.on(BIKE));
    }

    @Test
    @DisplayName("F-RNT-17 1~4단계 24시간 안에 이용자 2명이 보고하면 점검을 한 번 요청하고 재고를 줄여 새 대여를 막는다")
    void assigns() {
        String late = reports.ticket(THIRD_USER, BIKE, now());

        assertThat(reportBy(USER)).satisfies(ReportSignatureMismatchTest::isCounted);
        assertThat(fixture.count("usage_restriction")).isZero();
        assertThat(availableCount()).isOne();

        assertThat(reportBy(OTHER_USER)).satisfies(ReportSignatureMismatchTest::isCounted);
        assertThat(reportSignatureMismatch.execute(report(THIRD_USER, BIKE, late, wrong)))
                .satisfies(ReportSignatureMismatchTest::isCounted);

        assertThat(fixture.row("SELECT * FROM usage_restriction"))
                .containsEntry("reason_type", "BAD_SIGNATURE")
                .containsEntry("status", "ACTIVE")
                .containsEntry("set_seq", 1L);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .singleElement()
                .satisfies(event -> assertThat(event.payload()).isEqualTo(json("""
                        {"bikeNo":"001-000001","reasonType":"BAD_SIGNATURE","action":"SET","setSeq":1,
                         "occurredAt":"2026-12-24T09:00:00+09:00"}
                        """)));
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
        assertThat(availableCount()).isZero();
        assertThatThrownBy(() -> rents.issueTicket(THIRD_USER))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_BIKE_NOT_AVAILABLE));
    }

    @Test
    @DisplayName("F-RNT-17 1단계 보고한 이용자, 대여 요청 번호, 후보별 신호 세기와 실패 응답을 저장한다")
    void stores() {
        String id = reports.ticket(USER, BIKE, now());

        reportSignatureMismatch.execute(report(USER, BIKE, id, wrong, null));

        assertThat(fixture.row("SELECT *, candidate_results::text AS candidates FROM signature_mismatch_report"))
                .containsEntry("bike_no", BIKE)
                .containsEntry("user_id", USER)
                .containsEntry("rent_request_id", id)
                .containsEntry("recheck_result", "MISMATCH")
                .hasEntrySatisfying(
                        "candidates",
                        value -> assertThat(json((String) value))
                                .isEqualTo(json("""
                                [{"rssi":-58,"lastResponse":{"signedPayload":"%s","signature":"%s"}},
                                 {"rssi":-58,"lastResponse":null}]
                                """.formatted(wrong.signedPayload(), wrong.signature()))));
    }

    @Test
    @DisplayName("F-RNT-17 3단계 같은 이용자가 여러 번 보고해도 1명으로 센다")
    void countsUserOnce() {
        assertThat(reportBy(USER).isCounted()).isTrue();
        assertThat(reportBy(USER).isCounted()).isTrue();

        assertThat(fixture.count("usage_restriction")).isZero();
    }

    @Test
    @DisplayName("F-RNT-17 3단계, F-RNT-27 탈퇴해 회원 번호를 지운 보고는 세지 않는다")
    void ignoresWithdrawnUser() {
        reportBy(USER);
        cleanWithdrawnUser.execute(USER, "W1", now());

        reportBy(OTHER_USER);
        assertThat(fixture.count("usage_restriction")).isZero();

        reportBy(THIRD_USER);
        assertThat(fixture.count("usage_restriction")).isOne();
    }

    @ParameterizedTest
    @CsvSource({"86399, 1", "86400, 0"})
    @DisplayName("F-RNT-17 4단계 24시간이 지난 보고는 세지 않는다")
    void countsWithinDay(long secondsLater, int restrictionCount) {
        reportBy(USER);

        clock.advance(Duration.ofSeconds(secondsLater));
        reportBy(OTHER_USER);

        assertThat(fixture.count("usage_restriction")).isEqualTo(restrictionCount);
    }

    @Test
    @DisplayName("F-RNT-17 3단계 센터 정비 완료로 지정이 풀리면 0명부터 다시 세고, 다시 2명이 되면 새 순번으로 지정한다")
    void countsAgainAfterRepair() {
        reportBy(USER);
        reportBy(OTHER_USER);
        clock.advance(Duration.ofHours(1));
        repair();

        clock.advance(Duration.ofHours(1));
        assertThat(reportBy(THIRD_USER).isCounted()).isTrue();
        assertThat(fixture.count("usage_restriction WHERE status = 'ACTIVE'")).isZero();
        assertThat(availableCount()).isOne();

        reportBy(USER);
        assertThat(fixture.row("SELECT * FROM usage_restriction WHERE status = 'ACTIVE'"))
                .containsEntry("reason_type", "BAD_SIGNATURE")
                .containsEntry("set_seq", 2L);
        assertThat(availableCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"RIDING", "TEMP_LOCKED", "RENT_PENDING"})
    @DisplayName("F-RNT-17 4단계, R-RNT-14 대기가 아닌 자전거도 지정하고 이용 상태와 재고는 그대로 둔다")
    void assignsOutsideStation(String status) {
        FieldSetup.place(fixture.jdbc(), status);

        reportBy(USER);
        reportBy(OTHER_USER);

        assertThat(fixture.row("SELECT * FROM usage_restriction")).containsEntry("reason_type", "BAD_SIGNATURE");
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", status);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-17 4단계, R-RNT-14 다른 사유로 이미 막힌 대기 자전거도 지정하되 재고를 또 줄이지 않는다")
    void keepsStockWhenAlreadyBlocked() {
        fixture.restrict(BIKE, "BREAKDOWN_REPORT", null, 1);

        reportBy(USER);
        reportBy(OTHER_USER);

        assertThat(fixture.count("usage_restriction WHERE reason_type = 'BAD_SIGNATURE'"))
                .isOne();
        assertThat(availableCount()).isOne();
    }

    @Test
    @DisplayName("F-RNT-17 E1 다시 확인하니 맞으면 세지 않는다. 후보가 여럿이면 하나만 맞아도 맞은 것이다")
    void answersMatch() {
        reportBy(USER);

        ReportSignatureMismatchResult result = reportSignatureMismatch.execute(
                report(OTHER_USER, BIKE, reports.ticket(OTHER_USER, BIKE, now()), wrong, signedBy(device)));

        assertThat(result.recheckResult()).isEqualTo(RecheckResult.MATCH);
        assertThat(result.isCounted()).isFalse();
        assertThat(fixture.count("usage_restriction")).isZero();
    }

    @ParameterizedTest
    @CsvSource({"1, MATCH", "0, MISMATCH"})
    @DisplayName("F-RNT-17 2단계, D-RNT-146 단말을 교체하는 중이면 만료 전 이전 키의 서명도 맞은 것으로 본다")
    void acceptsPreviousKey(long expiresInSeconds, RecheckResult expected) {
        applyBikeChange.execute(TestDevice.on(BIKE).assetReplacing(device, START.plusSeconds(expiresInSeconds), 2));

        ReportSignatureMismatchResult result = reportSignatureMismatch.execute(
                report(USER, BIKE, reports.ticket(USER, BIKE, now()), signedBy(device)));

        assertThat(result.recheckResult()).isEqualTo(expected);
        assertThat(result.isCounted()).isEqualTo(expected == RecheckResult.MISMATCH);
    }

    @Test
    @DisplayName("F-RNT-17 E2 다른 이용자의 대여 요청이거나, 자전거가 다르거나, 없는 번호면 거절하고 저장하지 않는다")
    void rejectsOthers() {
        applyBikeChange.execute(TestDevice.on(BIKE_2).asset(1));
        String id = reports.ticket(USER, BIKE, now());

        assertRejected(() -> reportSignatureMismatch.execute(report(OTHER_USER, BIKE, id, wrong)));
        assertRejected(() -> reportSignatureMismatch.execute(report(USER, BIKE_2, id, wrong)));
        assertRejected(() ->
                reportSignatureMismatch.execute(report(USER, BIKE, "001-0193d4e7-1da0-7fa4-a501-f4c7b1632999", wrong)));

        assertThat(fixture.count("signature_mismatch_report")).isZero();
    }

    @Test
    @DisplayName("F-RNT-17 E4, D-RNT-86 24시간 안에 다른 자전거 2대를 이미 보고했으면 세지 않고 이상 건을 남긴다")
    void leavesRepeated() {
        reportBy(OTHER_USER);
        reportOn(BIKE_2, BIKE_3);

        String id = reports.ticket(USER, BIKE, now());
        ReportSignatureMismatchResult result = reportSignatureMismatch.execute(report(USER, BIKE, id, wrong));

        assertThat(result.recheckResult()).isEqualTo(RecheckResult.MISMATCH);
        assertThat(result.isCounted()).isFalse();
        assertThat(fixture.count("usage_restriction")).isZero();
        assertThat(fixture.row("SELECT *, evidence::text AS details FROM anomaly"))
                .containsEntry("anomaly_type", "SIGNATURE_REPEAT")
                .containsEntry("bike_no", BIKE)
                .containsEntry("related_id", id)
                .containsEntry("dedupe_key", "SIGNATURE_REPEAT:" + id)
                .hasEntrySatisfying(
                        "details",
                        value -> assertThat(json((String) value)).isEqualTo(json("""
                                {"reportId":"%d","otherBikeNos":["001-000002","001-000003"]}
                                """.formatted(result.reportId()))));
    }

    @Test
    @DisplayName("F-RNT-17 E4 확인할 수 없거나(E5) 늦게 도착한(E6) 반복 보고도 이상 건을 남긴다")
    void leavesRepeatedWhenNotCountable() {
        String old = reports.ticket(USER, BIKE, now().minusDays(1));
        reportOn(BIKE_2, BIKE_3);
        String silent = reports.ticket(USER, BIKE, now());

        reportSignatureMismatch.execute(report(USER, BIKE, old, wrong));
        reportSignatureMismatch.execute(report(USER, BIKE, silent, wrong, null));

        assertThat(fixture.jdbc()
                        .sql("SELECT related_id FROM anomaly WHERE anomaly_type = 'SIGNATURE_REPEAT'")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder(old, silent);
    }

    @Test
    @DisplayName("F-RNT-17 E4 이미 보고한 2대를 다시 보고한 것은 반복 보고가 아니고, 하루가 지나면 다시 센다")
    void countsSameBikesAgain() {
        reportOn(BIKE, BIKE_2);

        assertThat(reportBy(USER).isCounted()).isTrue();

        reportOn(BIKE_3);
        clock.advance(Duration.ofHours(24));
        assertThat(reportBy(USER).isCounted()).isTrue();
        assertThat(fixture.count("anomaly WHERE bike_no = '001-000001'")).isZero();
    }

    @Test
    @DisplayName("F-RNT-17 E1·E4 반복 보고라도 서명이 맞으면 이상 건을 남기지 않는다")
    void leavesNothingWhenMatch() {
        reportOn(BIKE_2, BIKE_3);

        ReportSignatureMismatchResult result = reportSignatureMismatch.execute(
                report(USER, BIKE, reports.ticket(USER, BIKE, now()), signedBy(device)));

        assertThat(result.recheckResult()).isEqualTo(RecheckResult.MATCH);
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("F-RNT-17 E5, D-RNT-248 응답이 없던 후보가 섞였으면 저장만 하고 세지 않는다")
    void ignoresSilentCandidate() {
        reportBy(USER);

        ReportSignatureMismatchResult mixed = reportSignatureMismatch.execute(
                report(OTHER_USER, BIKE, reports.ticket(OTHER_USER, BIKE, now()), wrong, null));
        ReportSignatureMismatchResult silent = reportSignatureMismatch.execute(
                report(THIRD_USER, BIKE, reports.ticket(THIRD_USER, BIKE, now()), (SignedText) null));

        assertThat(List.of(mixed, silent)).allSatisfy(result -> {
            assertThat(result.recheckResult()).isEqualTo(RecheckResult.MISMATCH);
            assertThat(result.isCounted()).isFalse();
        });
        assertThat(fixture.count("signature_mismatch_report")).isEqualTo(3);
        assertThat(fixture.count("usage_restriction")).isZero();
    }

    @Test
    @DisplayName("F-RNT-17 E5 사전 조회 뒤에 단말이 차단돼 사본에 공개키가 없으면 세지 않는다")
    void ignoresWithoutKey() {
        String id = reports.ticket(USER, BIKE, now());
        applyBikeChange.execute(bikeWithoutKey(BIKE, 2, "ACTIVE"));

        ReportSignatureMismatchResult result = reportSignatureMismatch.execute(report(USER, BIKE, id, wrong));

        assertThat(result.recheckResult()).isEqualTo(RecheckResult.MISMATCH);
        assertThat(result.isCounted()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"86399, true", "86400, false"})
    @DisplayName("F-RNT-17 E6, D-RNT-248 시도권을 발급한 지 24시간이 지나 도착한 보고는 세지 않는다")
    void ignoresOldAttempt(long secondsLater, boolean isCounted) {
        String id = reports.ticket(USER, BIKE, now());

        clock.advance(Duration.ofSeconds(secondsLater));

        assertThat(reportSignatureMismatch
                        .execute(report(USER, BIKE, id, wrong))
                        .isCounted())
                .isEqualTo(isCounted);
    }

    @Test
    @DisplayName("F-RNT-17 E6, D-RNT-248 정비를 마치기 전에 시작한 시도의 보고는 정비 뒤에 도착해도 세지 않는다")
    void ignoresAttemptBeforeRepair() {
        String late = reports.ticket(THIRD_USER, BIKE, now());
        reportBy(USER);
        reportBy(OTHER_USER);
        clock.advance(Duration.ofHours(1));
        repair();
        clock.advance(Duration.ofHours(1));

        assertThat(reportSignatureMismatch
                        .execute(report(THIRD_USER, BIKE, late, wrong))
                        .isCounted())
                .isFalse();
        assertThat(reportBy(USER).isCounted()).isTrue();
        assertThat(fixture.count("usage_restriction WHERE status = 'ACTIVE'")).isZero();
    }

    @Test
    @DisplayName("F-RNT-17 E7 같은 대여 요청의 보고가 다시 오면 내용이 달라도 처음 결과를 돌려주고 다시 세지 않는다")
    void returnsFirstResult() {
        String id = reports.ticket(USER, BIKE, now());
        ReportSignatureMismatchResult first = reportSignatureMismatch.execute(report(USER, BIKE, id, wrong));

        assertThat(reportSignatureMismatch.execute(report(USER, BIKE, id, signedBy(device))))
                .isEqualTo(first);
        assertThat(fixture.count("signature_mismatch_report")).isOne();
    }

    @Test
    @DisplayName("F-RNT-17 E7·E2 시도권이 지워진 뒤에도 본인의 같은 보고에는 처음 결과를 돌려주고, 다른 이용자나 다른 자전거는 거절한다")
    void returnsFirstResultWithoutTicket() {
        String id = reports.ticket(USER, BIKE, now());
        ReportSignatureMismatchResult first = reportSignatureMismatch.execute(report(USER, BIKE, id, wrong));
        fixture.jdbc().sql("DELETE FROM rent_ticket").update();

        assertThat(reportSignatureMismatch.execute(report(USER, BIKE, id, wrong)))
                .isEqualTo(first);
        assertRejected(() -> reportSignatureMismatch.execute(report(OTHER_USER, BIKE, id, wrong)));
        assertRejected(() -> reportSignatureMismatch.execute(report(USER, BIKE_2, id, wrong)));
    }

    @ParameterizedTest
    @CsvSource({"%%%, c2ln", "cmVz, %%%"})
    @DisplayName("API-RNT-05 응답이 Base64가 아니면 입력 오류로 거절한다")
    void rejectsInvalidBase64(String signedPayload, String signature) {
        String id = reports.ticket(USER, BIKE, now());

        assertThatThrownBy(() -> reportSignatureMismatch.execute(
                        report(USER, BIKE, id, new SignedText(signedPayload, signature))))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_INVALID_REQUEST));
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 63, 65})
    @DisplayName("API-RNT-05 서명이 64바이트가 아니면 입력 오류로 거절하고, 두 이용자가 보내도 저장하거나 지정하지 않는다")
    void rejectsWrongSignatureLength(int length) {
        byte[] signature = Arrays.copyOf(Base64.getDecoder().decode(wrong.signature()), length);
        SignedText malformed =
                new SignedText(wrong.signedPayload(), Base64.getEncoder().encodeToString(signature));

        for (String userId : List.of(USER, OTHER_USER)) {
            String id = reports.ticket(userId, BIKE, now());
            assertThatThrownBy(() -> reportSignatureMismatch.execute(report(userId, BIKE, id, wrong, malformed)))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_INVALID_REQUEST));
        }

        assertThat(fixture.count("signature_mismatch_report")).isZero();
        assertThat(fixture.count("usage_restriction")).isZero();
        assertThat(availableCount()).isOne();
    }

    /** 지금 시작한 시도에서 서명이 틀린 보고 */
    private ReportSignatureMismatchResult reportBy(String userId) {
        return reportSignatureMismatch.execute(report(userId, BIKE, reports.ticket(userId, BIKE, now()), wrong));
    }

    /** {@link RentScenario#USER}가 여러 자전거를 차례로 보고한다. */
    private void reportOn(String... bikeNos) {
        for (String bikeNo : bikeNos) {
            if (!bikeNo.equals(BIKE)) {
                applyBikeChange.execute(TestDevice.on(bikeNo).asset(1));
            }
            assertThat(reportSignatureMismatch
                            .execute(report(USER, bikeNo, reports.ticket(USER, bikeNo, now()), wrong))
                            .recheckResult())
                    .isEqualTo(RecheckResult.MISMATCH);
        }
    }

    /** 센터에서 정비를 마치고 다시 대여소에 놓은 상태. bike가 지정을 반영한 뒤에 정비한다. */
    private void repair() {
        applyBikeChange.execute(BikeSnapshot.of(
                "001",
                BIKE,
                2L,
                "INSPECTION",
                device.publicKey(),
                null,
                null,
                List.of(reason("BAD_SIGNATURE", null, 1, true))));
        FieldSetup.place(fixture.jdbc(), "IN_REPAIR");
        assertThat(applyRepairCompletion
                        .execute(ApplyRepairCompletionCommand.builder()
                                .bikeNo(BIKE)
                                .repairNo("P1")
                                .bikeVersion(2)
                                .build())
                        .rejectCode())
                .isNull();
        applyBikeChange.execute(BikeSnapshot.of(
                "001",
                BIKE,
                3L,
                "ACTIVE",
                device.publicKey(),
                null,
                null,
                List.of(reason("BAD_SIGNATURE", null, 1, false))));
        FieldSetup.place(fixture.jdbc(), "IDLE");
        fixture.jdbc().sql("UPDATE station_stock SET available_count = 1").update();
    }

    private int availableCount() {
        return fixture.jdbc()
                .sql("SELECT available_count FROM station_stock WHERE station_id = ?")
                .param(STATION)
                .query(Integer.class)
                .single();
    }

    private OffsetDateTime now() {
        return clock.instant().atOffset(START.getOffset());
    }

    private static void isCounted(ReportSignatureMismatchResult result) {
        assertThat(result.recheckResult()).isEqualTo(RecheckResult.MISMATCH);
        assertThat(result.isCounted()).isTrue();
    }

    private static void assertRejected(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_NOT_OWNER));
    }
}
