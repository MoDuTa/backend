package com.moduta.rental.regional.application.ride;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.DeliverDeviceEvidence;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceCommand;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceCommand.Evidence;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceResult;
import com.moduta.rental.regional.application.device.dto.EvidenceKind;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.domain.permit.SignedText;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** 부록 B.1. 이용 중에 단말을 교체해 순번이 1부터 다시 시작한 대여의 사건. 09:00에 앞 단말로 빌렸고 앞 단말의 키도 아직 받는다. */
@RentTest
class ReplacedDeviceTest {

    @Autowired
    RentScenario rents;

    @Autowired
    RideScenario rides;

    @Autowired
    DeliverDeviceEvidence deliverDeviceEvidence;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice before;
    TestDevice after;
    String id;

    @BeforeEach
    void replaceDevice() {
        before = rents.prepare();
        id = rides.ride(before);
        after = TestDevice.on(BIKE);
        applyBikeChange.execute(after.assetReplacing(before, START.plusDays(1), 2));
        // 앱이 전달하는 사건의 시각을 알 수 있게 새 단말의 시각 기준점을 만든다
        rides.send(after, TestEvent.lockWithoutRental(1, BOOT, rents.elapsed()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-RNT-03 A4-1, D-RNT-181 두 단말의 잠금을 함께 보내면 순서와 상관없이 새 단말의 마지막 잠금으로만 종료 시각을 앞당긴다")
    void movesAdminReturnToLastLock(boolean isNewFirst) {
        clock.advance(Duration.ofMinutes(20));
        SignedText earlier = before.signEvent(rides.lockedElsewhere(42, id));
        clock.advance(Duration.ofMinutes(60));
        SignedText last = after.signEvent(rides.lockedElsewhere(2, id));
        clock.advance(Duration.ofMinutes(40));
        rides.endByAdmin(id, START.plusMinutes(120), 2_400);

        deliver(isNewFirst, earlier, last);

        // 새 단말의 기준점은 LTE 메시지로만 잡아 전송 지연 상한 10초를 뺀다(R-RNT-06)
        OffsetDateTime lastLockedAt = START.plusMinutes(80).minusSeconds(10);
        assertThat(fixture.count("rental WHERE ended_at = '%s'".formatted(lastLockedAt)))
                .as("종료 시각 %s", rides.rental(id).get("ended_at"))
                .isOne();
        assertThat(fixture.texts("SELECT concat_ws(':', revision, amount) FROM rental_fee ORDER BY revision"))
                .containsExactly("1:2400", "2:800");
        assertThat(rides.anomalies()).containsExactly("LOCK_AFTER_END");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("API-RNT-04, 부록 B.1 마지막 잠금의 사유는 순번이 작아도 새 단말의 것을 준다")
    void answersLastLockOfNewDevice(boolean isNewFirst) {
        SignedText denied = before.signEvent(rides.lockedElsewhere(42, id));
        SignedText loose = after.signEvent(rides.locked(2, id).withContent("isLeverLocked", false));

        DeliverDeviceEvidenceResult result = deliver(isNewFirst, denied, loose);

        assertThat(result.returnDenyReason()).isNull();
        assertThat(result.isLockIncomplete()).isTrue();
    }

    @Test
    @DisplayName("R-RNT-12, D-RNT-227 앞뒤 단말의 순번이 같아도 다른 잠금이므로 반납 불가와 잠금 미완료를 각각 알린다")
    void notifiesSameSeqOfEachDevice() {
        rides.send(before, rides.lockedElsewhere(5, id), loose(6));

        rides.send(after, rides.lockedElsewhere(5, id), loose(6));
        rides.send(after, rides.lockedElsewhere(5, id), loose(6));

        assertThat(rides.alerts())
                .containsExactly("RETURN_DENIED", "LOCK_INCOMPLETE", "RETURN_DENIED", "LOCK_INCOMPLETE");
        assertThat(rides.payloads("EV-RNT-07"))
                .extracting(notice -> notice.get("causeId").asString())
                .doesNotHaveDuplicates()
                .allMatch(causeId -> causeId.matches(id + ":(RETURN_DENIED:5|LOCK_INCOMPLETE:6)-[0-9a-f]{8}"));
    }

    @Test
    @DisplayName("부록 B.1, F-RNT-04 E4 새 단말의 잠금으로 반납한 뒤에 온 앞 단말의 사건은 순번이 커도 이상 건 없이 기록만 한다")
    void recordsOldDeviceAfterReturn() {
        TestEvent locked = rides.lockedElsewhere(42, id);
        TestEvent unlocked = rides.unlocked(43, id).with("bootNo", BOOT + 1);
        clock.advance(Duration.ofMinutes(20));
        rides.send(after, rides.locked(2, id));

        rides.send(before, locked, unlocked);

        assertThat(rides.anomalies()).isEmpty();
        assertThat(fixture.texts("SELECT handling FROM device_event WHERE event_seq > 40 ORDER BY event_seq"))
                .containsExactly("STALE", "STALE");
    }

    private TestEvent loose(long eventSeq) {
        return rides.locked(eventSeq, id).withContent("isLeverLocked", false);
    }

    private DeliverDeviceEvidenceResult deliver(boolean isReversed, SignedText... events) {
        List<Evidence> evidences = new ArrayList<>();
        for (SignedText event : events) {
            evidences.add(Evidence.builder()
                    .clientRef("ev-" + evidences.size())
                    .kind(EvidenceKind.EVENT)
                    .signedPayload(event.signedPayload())
                    .signature(event.signature())
                    .build());
        }
        if (isReversed) {
            Collections.reverse(evidences);
        }
        return deliverDeviceEvidence.execute(DeliverDeviceEvidenceCommand.builder()
                .userId(USER)
                .bikeNo(BIKE)
                .evidences(evidences)
                .build());
    }
}
