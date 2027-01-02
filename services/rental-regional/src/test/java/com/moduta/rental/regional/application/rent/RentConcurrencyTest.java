package com.moduta.rental.regional.application.rent;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.ReceiveDeviceEvents;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.rent.dto.ApproveRentResult;
import com.moduta.rental.regional.application.report.ApplySiteCheck;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand.SiteResult;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

@RentTest
class RentConcurrencyTest {

    @Autowired
    IssueRentTicket issueRentTicket;

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    ReissuePermitToken reissuePermitToken;

    @Autowired
    ApplySiteCheck applySiteCheck;

    @Autowired
    RentScenario scenario;

    @Autowired
    CopyFixture fixture;

    TestDevice device;

    @BeforeEach
    void prepare() {
        device = scenario.prepare();
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-01 E6 두 이용자가 같은 자전거를 함께 승인하면 한 명만 잡고 다른 한 명은 선점됨으로 거절된다")
    void takesBikeOnce() {
        String first = scenario.issueTicket(USER);
        String second = scenario.issueTicket(OTHER_USER);
        SignedText firstResponse = scenario.response(device, first, 1, nonce(1));
        SignedText secondResponse = scenario.response(device, second, 1, nonce(2));

        var outcomes = ConcurrentCalls.together(
                () -> scenario.approve(USER, first, firstResponse),
                () -> scenario.approve(OTHER_USER, second, secondResponse));

        assertThat(outcomes).filteredOn(outcome -> outcome.error() == null).hasSize(1);
        assertThat(outcomes)
                .filteredOn(outcome -> outcome.error() != null)
                .singleElement()
                .satisfies(outcome -> assertThat(outcome.error())
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_BIKE_TAKEN)));
        assertThat(fixture.count("rent_request")).isOne();
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 0);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-25 E1 대여 승인과 미발견 반영이 함께 오면 하나만 되고 재고는 한 번만 줄어든다")
    void takesOrLosesBike() {
        String id = scenario.issueTicket(USER);
        SignedText response = scenario.response(device, id, 1, nonce(1));

        var outcomes = ConcurrentCalls.<Object>together(
                () -> scenario.approve(USER, id, response),
                () -> applySiteCheck.execute(ApplySiteCheckCommand.builder()
                        .bikeNo(BIKE)
                        .reportId("P1")
                        .decisionId("D1")
                        .siteResult(SiteResult.NOT_FOUND)
                        .checkedAt(START)
                        .build()));

        boolean isRented = outcomes.getFirst().error() == null;
        ApplySiteCheckResult siteCheck =
                (ApplySiteCheckResult) Objects.requireNonNull(outcomes.getLast().value());
        assertThat(siteCheck.rejectCode()).isEqualTo(isRented ? RejectCode.STATE_MISMATCH : null);
        assertThat(fixture.row("SELECT * FROM bike_usage"))
                .containsEntry("usage_status", isRented ? "RENT_PENDING" : "UNRECOVERED");
        assertThat(fixture.count("rent_request")).isEqualTo(isRented ? 1 : 0);
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 0);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("API-RNT-03 같은 대여 요청의 승인이 함께 와도 한 번만 선점하고 같은 허가값과 세션 키를 준다")
    void approvesOnce() {
        String id = scenario.issueTicket(USER);
        SignedText response = scenario.response(device, id, 1, nonce(1));

        var outcomes = ConcurrentCalls.twice(() -> scenario.approve(USER, id, response));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        List<ApproveRentResult> results = outcomes.stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .toList();
        assertThat(results)
                .extracting(ApproveRentResult::getPermit)
                .containsOnly(results.getFirst().getPermit());
        assertThat(results)
                .extracting(ApproveRentResult::getSessionKey)
                .containsOnly(results.getFirst().getSessionKey());
        assertThat(fixture.count("rent_request")).isOne();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("R-RNT-04 열림 증거와 관리자의 실패 확정이 함께 와도 요청, 자전거, 재고가 한 결과로 맞는다")
    void decidesOnce() {
        String id = scenario.approve(device, USER);
        ReceiveDeviceMessageCommand opened =
                device.eventReport(BOOT, scenario.elapsed(), scenario.opened(1, id, nonce(1)));

        var outcomes = ConcurrentCalls.together(() -> receiveDeviceEvents.execute(opened), () -> {
            scenario.failByAdmin(id);
            return id;
        });

        // 관리자가 늦으면 이미 정해졌다고 거절되고, 먼저면 늦은 열림으로 다시 확정한다. 어느 쪽이든 대여는 하나다
        assertThat(outcomes.getFirst().error()).isNull();
        assertThat(scenario.request(id)).containsEntry("status", "CONFIRMED");
        assertThat(fixture.count("rental")).isOne();
        assertThat(fixture.row("SELECT * FROM bike_usage"))
                .containsEntry("usage_status", "RIDING")
                .containsEntry("rental_id", id);
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 0);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-01")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("R-RNT-04 앱의 승인과 LTE의 열림 증거가 함께 와도 서로 막지 않고 한 번만 확정한다")
    void confirmsOnce() {
        String id = scenario.approve(device, USER);
        ReceiveDeviceMessageCommand opened =
                device.eventReport(BOOT, scenario.elapsed(), scenario.opened(1, id, nonce(1)));
        List<Map<String, Object>> events =
                List.of(scenario.opened(1, id, nonce(1)).body());
        SignedText response = scenario.executedResponse(device, id, "OPEN", events);

        var outcomes = ConcurrentCalls.together(
                () -> receiveDeviceEvents.execute(opened), () -> scenario.approve(USER, id, response));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fixture.count("rental")).isOne();
        assertThat(fixture.count("device_event")).isOne();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-01")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-01 A4 한 이용자의 사전 조회가 함께 와도 유효한 시도권은 하나다")
    void issuesOneValidTicket() {
        var outcomes = ConcurrentCalls.twice(() -> issueRentTicket.execute(USER, device.bikeNo()));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fixture.count("rent_ticket WHERE status = 'VALID'")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("R-RNT-03 토큰 다시 받기가 함께 와도 발급 번호가 겹치지 않는다")
    void reissuesInOrder() {
        String id = scenario.approve(device, USER);

        var outcomes = ConcurrentCalls.twice(() -> reissuePermitToken.execute(USER, id));

        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).issueNo())
                .containsExactlyInAnyOrder(2, 3);
        assertThat(scenario.request(id)).containsEntry("attempt_deadline_at", timestamp());
    }

    private static java.sql.Timestamp timestamp() {
        return java.sql.Timestamp.from(START.plusSeconds(60).toInstant());
    }
}
