package com.moduta.rental.regional.application.rent;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.rent.dto.ReissuePermitTokenResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@RentTest
class ReissuePermitTokenTest {

    @Autowired
    ReissuePermitToken reissuePermitToken;

    @Autowired
    RentScenario scenario;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;

    @BeforeEach
    void prepare() {
        device = scenario.prepare();
    }

    @Test
    @DisplayName("F-RNT-01 A1-1, R-RNT-03 토큰을 세 번까지 다시 주고 시도 마감은 늘리지 않는다")
    void reissuesThreeTimes() {
        String id = scenario.approve(device, USER);

        for (int issueNo = 2; issueNo <= 4; issueNo++) {
            clock.advance(Duration.ofSeconds(10));
            ReissuePermitTokenResult result = reissuePermitToken.execute(USER, id);
            assertThat(result.issueNo()).isEqualTo(issueNo);
            assertThat(result.attemptDeadlineAt()).isEqualTo(START.plusSeconds(60));
        }

        assertClosed(id);
        assertThat(fixture.count("permit_token")).isEqualTo(4);
    }

    @Test
    @DisplayName("F-RNT-01 E5 시도 마감이 되면 다시 주지 않는다")
    void rejectsAfterDeadline() {
        String id = scenario.approve(device, USER);
        clock.advance(Duration.ofSeconds(60));

        assertClosed(id);
    }

    @Test
    @DisplayName("API-RNT-02 신고로 자리를 비운 대여 요청에는 다시 주지 않는다")
    void rejectsReleased() {
        String id = scenario.approve(device, USER);
        scenario.releaseByReport(id);

        assertClosed(id);
    }

    @Test
    @DisplayName("API-RNT-02, R-RNT-03 중앙 rental의 자리 잡기 결과를 기록하기 전이면 다시 주지 않고 잠시 후 다시 하게 한다")
    void rejectsBeforeSlotRecorded() {
        String id = scenario.approve(device, USER);
        fixture.jdbc()
                .sql("UPDATE rent_request SET slot_result = NULL, pass_mark_result = NULL, last_permit_at = NULL,"
                        + " session_key_enc = NULL")
                .update();

        assertCode(USER, id, RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE);
        assertThat(fixture.count("permit_token")).isOne();

        clock.advance(Duration.ofSeconds(60));
        assertClosed(id);
    }

    @Test
    @DisplayName("API-RNT-02 끝난 지 오래돼 허가 토큰을 지운 대여 요청에도 409로 답한다")
    void rejectsAfterTokensDeleted() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);
        fixture.jdbc().sql("DELETE FROM permit_token").update();

        assertClosed(id);
    }

    @Test
    @DisplayName("API-RNT-02 남의 대여 요청이거나 아직 승인하지 않은 시도권이면 없는 요청, 다른 지역의 번호면 403으로 답한다")
    void rejectsNotOwned() {
        String ticketOnly = scenario.issueTicket(USER);
        assertCode(USER, ticketOnly, RentalErrorCode.RNT_RENT_REQUEST_NOT_FOUND);

        assertCode(USER, "002-0193d4e7-1da0-7fa4-a501-f4c7b1632001", RentalErrorCode.RNT_TENANT_MISMATCH);

        String id = scenario.approve(device, USER);
        assertCode(OTHER_USER, id, RentalErrorCode.RNT_RENT_REQUEST_NOT_FOUND);
    }

    private void assertClosed(String id) {
        assertCode(USER, id, RentalErrorCode.RNT_ATTEMPT_CLOSED);
    }

    private void assertCode(String userId, String id, RentalErrorCode expected) {
        assertThatThrownBy(() -> reissuePermitToken.execute(userId, id))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }
}
