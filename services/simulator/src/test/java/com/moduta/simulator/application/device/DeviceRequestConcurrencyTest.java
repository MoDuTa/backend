package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.BIKE;
import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.AppFixture.proof;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static com.moduta.simulator.domain.device.SessionRequestType.SESSION_END;
import static com.moduta.simulator.domain.device.SessionRequestType.TEMP_UNLOCK;
import static com.moduta.simulator.domain.device.TestRental.SESSION_KEY;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.dto.HandleSessionRequestCommand;
import com.moduta.simulator.application.device.dto.HandleSessionRequestResult;
import com.moduta.simulator.application.device.dto.UnlockWithPermitResult;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestRental;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class DeviceRequestConcurrencyTest {

    @Autowired
    RespondToPermitToken respondToPermitToken;

    @Autowired
    UnlockWithPermit unlockWithPermit;

    @Autowired
    HandleSessionRequest handleSessionRequest;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    private String deviceId;

    @BeforeEach
    void createDevice() {
        clock.moveTo(START.toZonedDateTime());
        deviceId = app.createDevice();
    }

    @RepeatedTest(5)
    @DisplayName("F-SIM-08 E6 같은 허가값이 동시에 두 번 와도 잠금은 한 번만 열리고 사건은 두 건뿐이다")
    void unlocksOnce() {
        SignedValue permit = TestRental.permit(app.respondToRent(RENTAL), RENTAL, 0);
        String candidate = app.candidate();

        List<Outcome<UnlockWithPermitResult>> outcomes =
                ConcurrentCalls.twice(() -> unlockWithPermit.execute(candidate, permit));

        assertThat(outcomes)
                .extracting(outcome -> outcome.value().getResult())
                .containsExactlyInAnyOrder(UnlockWithPermitResult.Outcome.OK, UnlockWithPermitResult.Outcome.REJECTED);
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
    }

    @RepeatedTest(5)
    @DisplayName("F-SIM-07 A2 해제와 재확인이 겹쳐도 열렸으면 해제 기록을 답하고, 열리지 않았으면 이전 허가값이 거절된다")
    void unlockAndRecheckTogether() {
        SignedValue permit = TestRental.permit(app.respondToRent(RENTAL), RENTAL, 0);
        SignedValue token = TestRental.token("RENT", BIKE, RENTAL, 2);
        String candidate = app.candidate();

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> unlockWithPermit.execute(candidate, permit).getResult(),
                () -> TestRental.json(
                                respondToPermitToken.execute(candidate, token).getDeviceResponse())
                        .has("deviceNonce"));

        boolean hasNewNonce = (boolean) outcomes.getLast().value();
        assertThat(outcomes.getFirst().value())
                .isEqualTo(hasNewNonce ? UnlockWithPermitResult.Outcome.REJECTED : UnlockWithPermitResult.Outcome.OK);
        assertThat(app.devices().device(deviceId)).containsEntry("lock_state", hasNewNonce ? "LOCKED" : "OPEN");
        assertThat(app.pendingSeqs()).hasSize(hasNewNonce ? 0 : 2);
    }

    @RepeatedTest(5)
    @DisplayName("F-SIM-09 A3 같은 요청 증명이 동시에 두 번 와도 한 번만 실행하고 둘 다 같은 증거를 받는다")
    void executesSameProofOnce() {
        app.rent(RENTAL);
        app.lock(deviceId);
        HandleSessionRequestCommand command =
                AppFixture.command(app.candidate(), TEMP_UNLOCK, RENTAL, proof(SESSION_KEY, TEMP_UNLOCK, RENTAL, 1));

        List<Outcome<HandleSessionRequestResult>> outcomes =
                ConcurrentCalls.twice(() -> handleSessionRequest.execute(command));

        assertThat(outcomes)
                .extracting(outcome -> outcome.value().getEvidence().encodedSignature())
                .containsOnly(app.pendingEvents().getLast().encodedSignature());
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L, 3L);
    }

    @RepeatedTest(5)
    @DisplayName("F-SIM-09 임시잠금 해제와 세션 종료가 겹쳐도 차례로 처리해 순번이 겹치지 않는다")
    void serializesDifferentRequests() {
        app.rent(RENTAL);
        app.lock(deviceId);
        String candidate = app.candidate();

        List<Outcome<HandleSessionRequestResult.Outcome>> outcomes = ConcurrentCalls.together(
                () -> handleSessionRequest
                        .execute(AppFixture.command(
                                candidate, TEMP_UNLOCK, RENTAL, proof(SESSION_KEY, TEMP_UNLOCK, RENTAL, 1)))
                        .getResult(),
                () -> handleSessionRequest
                        .execute(AppFixture.command(
                                candidate, SESSION_END, RENTAL, proof(SESSION_KEY, SESSION_END, RENTAL, 2)))
                        .getResult());

        boolean isUnlocked = outcomes.getFirst().value() == HandleSessionRequestResult.Outcome.OK;
        assertThat(outcomes.getFirst().value())
                .isIn(HandleSessionRequestResult.Outcome.OK, HandleSessionRequestResult.Outcome.NO_SESSION);
        assertThat(outcomes.getLast().value()).isEqualTo(HandleSessionRequestResult.Outcome.OK);
        assertThat(app.pendingSeqs()).hasSize(isUnlocked ? 4 : 3);
        assertThat(app.devices().device(deviceId)).containsEntry("lock_state", isUnlocked ? "OPEN" : "LOCKED");
    }
}
