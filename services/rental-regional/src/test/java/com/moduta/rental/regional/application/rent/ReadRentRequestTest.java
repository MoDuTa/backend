package com.moduta.rental.regional.application.rent;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.ReceiveDeviceEvents;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.rent.dto.ReadRentRequestResult;
import com.moduta.rental.regional.application.rent.dto.ReadRentRequestResult.Badge;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rent.FailReason;
import com.moduta.rental.regional.domain.rent.RentRequestStatus;
import java.time.Duration;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@RentTest
class ReadRentRequestTest {

    @Autowired
    ReadRentRequest readRentRequest;

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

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
    @DisplayName("F-RNT-02 2단계 해제 대기는 마지막 허가값에서 15초가 지나면 결과 확인 중, 이관되면 관리자 확인 중이다")
    void readsPending() {
        String id = scenario.approve(device, USER);
        clock.advance(Duration.ofSeconds(15));
        assertThat(read(id).status()).isEqualTo(RentRequestStatus.PENDING_UNLOCK);
        assertThat(read(id).badge()).isNull();
        assertThat(read(id).rental()).isNull();

        clock.advance(Duration.ofSeconds(1));
        assertThat(read(id).badge()).isEqualTo(Badge.CHECKING);

        scenario.escalate(id);
        assertThat(read(id).badge()).isEqualTo(Badge.ADMIN_CHECKING);
    }

    @Test
    @DisplayName("F-RNT-02 2단계 대여 확정이면 대여 번호, 시작 시각, 반납 예정 시각을 준다")
    void readsConfirmed() {
        String id = scenario.approve(device, USER);
        receiveDeviceEvents.execute(
                device.eventReport(RentScenario.BOOT, scenario.elapsed(), scenario.opened(1, id, nonce(1))));

        ReadRentRequestResult result = read(id);

        assertThat(result.status()).isEqualTo(RentRequestStatus.CONFIRMED);
        assertThat(result.badge()).isNull();
        assertThat(Objects.requireNonNull(result.rental()).rentalId()).isEqualTo(id);
        assertThat(result.rental().startedAt()).isEqualTo(START);
        assertThat(result.rental().dueAt()).isEqualTo(START.plusHours(1));
        assertThat(result.canReportUnlockFailure()).isTrue();
    }

    @Test
    @DisplayName("F-RNT-02 2단계 실패면 사유를 준다")
    void readsFailed() {
        String id = scenario.approve(device, USER);
        scenario.failByAdmin(id);

        assertThat(read(id).status()).isEqualTo(RentRequestStatus.FAILED);
        assertThat(read(id).failReason()).isEqualTo(FailReason.ADMIN_FAILED);
        assertThat(read(id).badge()).isNull();
    }

    @Test
    @DisplayName("F-RNT-02 신고 버튼은 마지막 허가값에서 24시간 안이고 처리 전인 신고가 없을 때만 준다")
    void offersReport() {
        String id = scenario.approve(device, USER);
        assertThat(read(id).canReportUnlockFailure()).isTrue();

        fixture.jdbc().sql("""
                        INSERT INTO user_report (report_id, report_type, target_type, target_id, user_id, reported_at)
                        VALUES ('001-P1', 'UNLOCK_FAIL', 'RENT_REQUEST', ?, ?, ?)
                        """).params(id, USER, START).update();
        assertThat(read(id).canReportUnlockFailure()).isFalse();

        fixture.jdbc().sql("DELETE FROM user_report").update();
        clock.advance(Duration.ofHours(24));
        assertThat(read(id).canReportUnlockFailure()).isFalse();
    }

    @Test
    @DisplayName("F-RNT-02 E1 본인의 대여 요청이 없으면 비어 있고, 다른 지역의 번호면 403으로 답한다")
    void readsNothing() {
        String id = scenario.approve(device, USER);

        assertThat(readRentRequest.execute(OTHER_USER, id)).isEmpty();
        assertThat(readRentRequest.execute(USER, "001-0193d4e7-1da0-7fa4-a501-f4c7b1632099"))
                .isEmpty();
        assertThatThrownBy(() -> readRentRequest.execute(USER, "002-0193d4e7-1da0-7fa4-a501-f4c7b1632001"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_TENANT_MISMATCH));
    }

    private ReadRentRequestResult read(String id) {
        return readRentRequest.execute(USER, id).orElseThrow();
    }
}
