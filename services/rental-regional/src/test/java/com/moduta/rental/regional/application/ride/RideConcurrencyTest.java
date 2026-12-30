package com.moduta.rental.regional.application.ride;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.DeliverDeviceEvidence;
import com.moduta.rental.regional.application.device.ReceiveDeviceEvents;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceCommand;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceCommand.Evidence;
import com.moduta.rental.regional.application.device.dto.EvidenceKind;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.ride.dto.ApproveTempUnlockCommand;
import com.moduta.rental.regional.application.ride.dto.ApproveTempUnlockResult;
import com.moduta.rental.regional.domain.permit.DeviceCrypto.Ephemeral;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.rental.RideEnd;
import com.moduta.rental.regional.domain.templock.TempUnlockReason;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@RentTest
class RideConcurrencyTest {

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    DeliverDeviceEvidence deliverDeviceEvidence;

    @Autowired
    IssueTempUnlockTicket issueTempUnlockTicket;

    @Autowired
    ApproveTempUnlock approveTempUnlock;

    @Autowired
    RideEnding endings;

    @Autowired
    RentalRepository rentals;

    @Autowired
    TransactionTemplate transaction;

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
        clock.advance(Duration.ofMinutes(30));
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-03 A2 같은 잠금이 LTE와 앱으로 함께 와도 반납과 요금은 한 번이다")
    void returnsOnce() {
        TestEvent locked = rides.locked(2, id);

        var outcomes = ConcurrentCalls.together(
                () -> receiveDeviceEvents.execute(message(locked)),
                () -> deliverDeviceEvidence.execute(evidence(locked)));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(rides.rental(id)).containsEntry("status", "ENDED").containsEntry("fee_revision", 1);
        assertThat(rides.lockResults()).containsExactly("RETURNED");
        assertThat(rides.payloads("EV-RNT-02")).hasSize(1);
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
        assertThat(rides.alerts()).containsExactly("RETURN_DONE");
        assertThat(fixture.row("SELECT * FROM station_stock WHERE station_id = '001-S2'"))
                .containsEntry("available_count", 1);
    }

    @RepeatedTest(10)
    @DisplayName("부록 B.1 잠금과 그 뒤의 해제가 따로 함께 와도 마지막 상태는 순번이 뒤인 해제다")
    void keepsLatestState() {
        TestEvent locked = rides.lockedElsewhere(2, id);
        TestEvent unlocked = rides.unlocked(3, id);

        var outcomes = ConcurrentCalls.together(
                () -> receiveDeviceEvents.execute(message(locked)),
                () -> deliverDeviceEvidence.execute(evidence(unlocked)));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(rides.usage()).containsEntry("usage_status", "RIDING").containsEntry("state_event_seq", 3L);
    }

    @RepeatedTest(10)
    @DisplayName("S3 반납과 다른 종료가 함께 와도 대여는 한 번만 끝나고 첫 확정 요금은 하나다")
    void endsOnce() {
        ReceiveDeviceMessageCommand locked = message(rides.locked(2, id));

        var outcomes = ConcurrentCalls.together(() -> receiveDeviceEvents.execute(locked), () -> {
            transaction.executeWithoutResult(status -> {
                Rental rental = rentals.findForUpdate(id).orElseThrow();
                if (!rental.isEnded()) {
                    endings.end(
                            rental,
                            RideEnd.of(rental, EndReason.ADMIN_CLOSED, START.plusMinutes(30), null),
                            START.plusMinutes(30));
                }
            });
            return null;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(rides.rental(id)).containsEntry("status", "ENDED").containsEntry("fee_revision", 1);
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
        assertThat(rides.payloads("EV-RNT-11")).hasSize(1);
        assertThat(fixture.count("rental_fee")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("API-RNT-08 같은 응답의 승인이 함께 와도 같은 허가값과 세션 키를 준다")
    void approvesOnce() {
        rides.send(device, rides.lockedElsewhere(2, id));
        String unlockId = issueTempUnlockTicket
                .execute(USER, id, TempUnlockReason.NO_SESSION)
                .unlockRequestId();
        Map<String, Object> body =
                device.responseBody(unlockId, 1, nonce(5), Ephemeral.create().publicKey(), BOOT, rents.elapsed());
        body.put("purpose", "TEMP_UNLOCK");
        ApproveTempUnlockCommand command = ApproveTempUnlockCommand.builder()
                .userId(USER)
                .unlockRequestId(unlockId)
                .deviceResponse(device.signText(body))
                .build();

        var outcomes = ConcurrentCalls.twice(() -> approveTempUnlock.execute(command));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        List<ApproveTempUnlockResult> results =
                outcomes.stream().map(outcome -> outcome.value()).toList();
        assertThat(results.getFirst()).isEqualTo(results.getLast());
    }

    private ReceiveDeviceMessageCommand message(TestEvent event) {
        return device.eventReport(BOOT, rents.elapsed(), event);
    }

    private DeliverDeviceEvidenceCommand evidence(TestEvent event) {
        SignedText signed = device.signEvent(event);
        return DeliverDeviceEvidenceCommand.builder()
                .userId(USER)
                .bikeNo(BIKE)
                .evidences(List.of(Evidence.builder()
                        .clientRef("ev-0")
                        .kind(EvidenceKind.EVENT)
                        .signedPayload(signed.signedPayload())
                        .signature(signed.signature())
                        .build()))
                .build();
    }
}
