package com.moduta.rental.regional.application.ride;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.ride.dto.GetMyActiveRentalResult;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@RentTest
class GetMyActiveRentalTest {

    @Autowired
    GetMyActiveRental getMyActiveRental;

    @Autowired
    RentScenario rents;

    @Autowired
    RideScenario rides;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;
    String id;

    @BeforeEach
    void ride() {
        device = rents.prepare();
        id = rides.ride(device);
    }

    @Test
    @DisplayName("F-RNT-10 2단계 이용 중이면 남은 시간과 도난 전환 예정 시각을 주고, 잠갔으면 임시잠금으로 답한다")
    void showsRiding() {
        clock.advance(Duration.ofMinutes(20));
        rides.send(device, rides.lockedElsewhere(2, id));

        GetMyActiveRentalResult rental = get();

        assertThat(rental.tenantId()).isEqualTo("001");
        assertThat(rental.bikeNo()).isEqualTo(BIKE);
        assertThat(rental.status()).isEqualTo(RentalStatus.RIDING);
        assertThat(rental.usageStatus()).isEqualTo(UsageStatus.TEMP_LOCKED);
        assertThat(rental.startedAt()).isEqualTo(START);
        assertThat(rental.dueAt()).isEqualTo(START.plusHours(1));
        assertThat(rental.remainingSeconds()).isEqualTo(40 * 60);
        assertThat(rental.estimatedOverFee()).isNull();
        assertThat(rental.theftConvertAt()).isEqualTo(START.plusHours(5));
        assertThat(rental.canReport()).isTrue();
    }

    @Test
    @DisplayName("F-RNT-10 2단계 연체면 지금까지의 초과 요금을 주고, 도난 보류 중이면 도난 전환 예정 시각을 주지 않는다")
    void showsOverdue() {
        clock.advance(Duration.ofMinutes(80));
        fixture.jdbc()
                .sql("UPDATE rental SET status = 'OVERDUE', is_theft_hold = true")
                .update();

        GetMyActiveRentalResult rental = get();

        assertThat(rental.status()).isEqualTo(RentalStatus.OVERDUE);
        assertThat(rental.remainingSeconds()).isZero();
        assertThat(rental.estimatedOverFee()).isEqualTo(800);
        assertThat(rental.theftConvertAt()).isNull();
        assertThat(rental.isTheftHold()).isTrue();
    }

    @Test
    @DisplayName("F-RNT-10, D-RNT-237 고정한 요금 항목이 없으면 예상 요금은 비우고 도난 전환 예정 시각은 지금 정책의 도난 기준으로 준다")
    void hidesUnknownFee() {
        fixture.jdbc().sql("""
                        UPDATE rental SET status = 'OVERDUE', policy_version = NULL, charge_unit_minutes = NULL,
                            unit_fee = NULL, grace_minutes = NULL, theft_hours = NULL
                        """).update();

        assertThat(get().estimatedOverFee()).isNull();
        assertThat(get().theftConvertAt()).isEqualTo(START.plusHours(5));

        fixture.jdbc().sql("DELETE FROM policy_copy").update();
        assertThat(get().theftConvertAt()).isNull();
    }

    @Test
    @DisplayName("F-RNT-10, F-RNT-05 E1, F-RNT-06 E1 처리 전 신고가 있으면 같은 대여를 다시 신고할 수 없다")
    void hidesReportWhenReceived() {
        fixture.jdbc()
                .sql("""
                        INSERT INTO user_report
                            (report_id, report_type, target_type, target_id, user_id, reported_at, content, latitude,
                             longitude)
                        VALUES ('001-P1', 'RETURN_FAIL', 'RENTAL', :id, :userId, :now, '반납이 안 돼요', 37.5, 127.0)
                        """)
                .param("id", id)
                .param("userId", USER)
                .param("now", START)
                .update();

        assertThat(get().canReport()).isFalse();
    }

    @Test
    @DisplayName("F-RNT-10 E1·E3 다른 사람의 대여나 없는 대여, 끝난 대여면 비워 답한다")
    void hidesOthers() {
        assertThat(getMyActiveRental.execute(OTHER_USER, id)).isEmpty();
        assertThat(getMyActiveRental.execute(USER, id + "9")).isEmpty();

        rides.send(device, rides.locked(2, id));

        assertThat(getMyActiveRental.execute(USER, id)).isEmpty();
    }

    private GetMyActiveRentalResult get() {
        return getMyActiveRental.execute(USER, id).orElseThrow();
    }
}
