package com.moduta.rental.central.application.history;

import static com.moduta.rental.central.application.history.HandoverSample.ADMIN;
import static com.moduta.rental.central.application.history.HandoverSample.round;
import static com.moduta.rental.central.application.history.HistoryFixture.OTHER_TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.USER;
import static com.moduta.rental.central.application.history.HistoryFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.central.application.history.dto.SwitchHandoverCommand;
import com.moduta.rental.central.application.history.dto.SwitchHandoverCommand.Action;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.handover.HandoverRound;
import com.moduta.rental.central.domain.handover.HandoverVerification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 시험 자료의 검증은 모두 12/19 05:00에 읽은 원본이다. */
@HistoryTest
class SwitchHandoverTest {

    @Autowired
    SwitchHandover switchHandover;

    @Autowired
    GetPreservedRental getPreservedRental;

    @Autowired
    HistoryFixture fixture;

    @BeforeEach
    void setUp() {
        fixture.moveTo("2026-12-29T10:00:00");
    }

    @Test
    @DisplayName("API-RNT-54 통과한 차수로 전환하면 그 지자체의 상세 조회가 열리고, 다시 와도 처음 시각을 답한다")
    void switches() {
        fixture.addRide("001-R1", USER, "2026-12-10T10:00:00");
        fixture.preserve("001-R1");
        fixture.addVerification(TENANT, 1, true);
        fixture.addVerification(OTHER_TENANT, 2, false);
        assertCannotRead();

        HandoverVerification switched = execute(1, Action.SWITCH);
        assertThat(switched.switchedAt()).isAtSameInstantAs(time("2026-12-29T10:00:00"));
        assertThat(switched.invalidatedAt()).isNull();
        assertThat(getPreservedRental
                        .execute(new TenantId(TENANT), "001-R1")
                        .ride()
                        .getRideId())
                .isEqualTo("001-R1");

        fixture.moveTo("2026-12-29T11:00:00");
        assertThat(execute(1, Action.SWITCH).switchedAt()).isAtSameInstantAs(time("2026-12-29T10:00:00"));
    }

    @Test
    @DisplayName("API-RNT-54 검증이 없거나 통과하지 못했거나 종료 적용 번호가 다르면 전환하지 않는다")
    void rejectsUnverified() {
        assertRejected(1, Action.SWITCH, RentalErrorCode.RNT_HANDOVER_NOT_VERIFIED);
        fixture.addVerification(TENANT, 1, false);
        assertRejected(1, Action.SWITCH, RentalErrorCode.RNT_HANDOVER_NOT_VERIFIED);

        fixture.addVerification(TENANT, 2, true);
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> switchHandover.execute(SwitchHandoverCommand.builder()
                        .round(new HandoverRound(TENANT, 43, 2))
                        .action(Action.SWITCH)
                        .operatorId(ADMIN)
                        .build()))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(RentalErrorCode.RNT_HANDOVER_NOT_VERIFIED);
    }

    @Test
    @DisplayName("D-RNT-210 통과한 차수가 여러 개면 가장 큰 차수로만 전환한다. 더 큰 차수가 통과하지 못했어도 같다")
    void switchesOnlyLatestRound() {
        fixture.addVerification(TENANT, 1, true);
        fixture.addVerification(TENANT, 2, true);
        assertRejected(1, Action.SWITCH, RentalErrorCode.RNT_HANDOVER_NOT_VERIFIED);

        fixture.addVerification(TENANT, 3, false);
        assertRejected(2, Action.SWITCH, RentalErrorCode.RNT_HANDOVER_NOT_VERIFIED);

        fixture.addVerification(TENANT, 4, true);
        assertThat(execute(4, Action.SWITCH).switchedAt()).isNotNull();
    }

    @Test
    @DisplayName("API-RNT-54 이미 다른 차수로 전환돼 있으면 전환됐다고 거절한다")
    void rejectsWhenOtherRoundSwitched() {
        fixture.switchToCentral(TENANT);
        fixture.addVerification(TENANT, 2, true);

        assertRejected(2, Action.SWITCH, RentalErrorCode.RNT_HANDOVER_SWITCHED);
        assertRejected(3, Action.SWITCH, RentalErrorCode.RNT_HANDOVER_SWITCHED);
        assertThat(execute(1, Action.SWITCH).switchedAt()).isAtSameInstantAs(time("2026-12-19T06:00:00"));
    }

    @Test
    @DisplayName("API-RNT-54 무효로 하면 전환을 되돌려 상세 조회를 닫고, 다시 와도 처음 무효로 한 시각을 답한다")
    void invalidates() {
        fixture.switchToCentral(TENANT);

        HandoverVerification invalidated = execute(1, Action.INVALIDATE);
        assertThat(invalidated.switchedAt()).isNull();
        assertThat(invalidated.invalidatedAt()).isAtSameInstantAs(time("2026-12-29T10:00:00"));
        assertCannotRead();

        fixture.moveTo("2026-12-29T11:00:00");
        assertThat(execute(1, Action.INVALIDATE).invalidatedAt()).isAtSameInstantAs(time("2026-12-29T10:00:00"));
        assertRejected(1, Action.SWITCH, RentalErrorCode.RNT_HANDOVER_NOT_VERIFIED);
    }

    @Test
    @DisplayName("API-RNT-54 전환하기 전의 통과한 차수도 무효로 할 수 있고, 통과하지 못한 차수는 거절한다")
    void invalidatesBeforeSwitch() {
        fixture.addVerification(TENANT, 1, true);
        fixture.addVerification(TENANT, 2, false);

        assertThat(execute(1, Action.INVALIDATE).invalidatedAt()).isNotNull();
        assertRejected(2, Action.INVALIDATE, RentalErrorCode.RNT_HANDOVER_NOT_VERIFIED);
        assertRejected(3, Action.INVALIDATE, RentalErrorCode.RNT_HANDOVER_NOT_VERIFIED);
    }

    @Test
    @DisplayName("API-RNT-54 앞 차수의 무효가 늦게 다시 와도 새 차수의 전환은 그대로다")
    void keepsNewSwitchOnLateInvalidation() {
        fixture.addVerification(TENANT, 1, true);
        fixture.invalidate(TENANT, 1, "2026-12-19T04:00:00");
        fixture.addVerification(TENANT, 2, true);
        execute(2, Action.SWITCH);

        execute(1, Action.INVALIDATE);

        assertThat(execute(2, Action.SWITCH).switchedAt()).isAtSameInstantAs(time("2026-12-29T10:00:00"));
    }

    @Test
    @DisplayName("D-RNT-210 무효로 한 시각이나 그 전에 읽은 원본의 차수로는 전환하지 않는다")
    void requiresSourceReadAfterInvalidation() {
        fixture.addVerification(TENANT, 1, true);
        fixture.addVerification(TENANT, 2, true);

        fixture.invalidate(TENANT, 1, "2026-12-19T05:00:00");
        assertRejected(2, Action.SWITCH, RentalErrorCode.RNT_HANDOVER_NOT_VERIFIED);

        fixture.invalidate(TENANT, 1, "2026-12-19T04:59:59");
        assertThat(execute(2, Action.SWITCH).switchedAt()).isNotNull();
    }

    private HandoverVerification execute(int verifyRound, Action action) {
        return switchHandover.execute(SwitchHandoverCommand.builder()
                .round(round(verifyRound))
                .action(action)
                .operatorId(ADMIN)
                .build());
    }

    private void assertRejected(int verifyRound, Action action, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> execute(verifyRound, action))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(code);
    }

    private void assertCannotRead() {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> getPreservedRental.execute(new TenantId(TENANT), "001-R1"))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(RentalErrorCode.RNT_DETAIL_NOT_SWITCHED);
    }
}
