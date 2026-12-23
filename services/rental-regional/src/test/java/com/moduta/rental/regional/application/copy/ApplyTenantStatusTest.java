package com.moduta.rental.regional.application.copy;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.stopAt;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.tenantEvent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.domain.copy.TenantStatusUpdate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@CopyTest
class ApplyTenantStatusTest {

    private static final OffsetDateTime TOMORROW = START.plusDays(1);

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    CopyFixture fixture;

    @Test
    @DisplayName("F-RNT-28 1·2단계 예정 등록·교체·취소는 예정만 바꾸고 현재 상태는 둔다. 저장할 때마다 회신한다")
    void changesScheduleOnly() {
        applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "ACTIVE", null));

        applyTenantStatus.execute(tenantEvent("SCHEDULE", 4, 3, "ACTIVE", stopAt(4, "PAUSED", TOMORROW)));
        assertThat(snapshot())
                .containsEntry("current_status", "ACTIVE")
                .containsEntry("applied_no", 3L)
                .containsEntry("latest_change_no", 4L)
                .containsEntry("reservation_no", 4L)
                .containsEntry("scheduled_status", "PAUSED")
                .containsEntry("is_scheduled_rental_allowed", false);

        applyTenantStatus.execute(tenantEvent("REPLACE", 5, 3, "ACTIVE", stopAt(5, "ENDED", TOMORROW)));
        assertThat(snapshot()).containsEntry("reservation_no", 5L).containsEntry("scheduled_status", "ENDED");

        applyTenantStatus.execute(tenantEvent("CANCEL", 6, 3, "ACTIVE", null));
        assertThat(snapshot())
                .containsEntry("current_status", "ACTIVE")
                .containsEntry("reservation_no", null)
                .containsEntry("scheduled_at", null);
        assertThat(savedNumbers()).containsExactly(3L, 4L, 5L, 6L);
    }

    @Test
    @DisplayName("F-RNT-28 5단계 적용 확정으로 중지되면 이용 중·연체 이용자에게 한 번 알리고 예정을 지운다(D-RNT-56)")
    void notifiesRiders() {
        fixture.addRental("001-R1", "001-000001", "U1", "RIDING");
        fixture.addRental("001-R2", "001-000002", "U2", "OVERDUE");
        fixture.addRental("001-R3", "001-000003", "U3", "ENDED");
        fixture.addRental("001-R4", "001-000004", null, "RIDING");
        applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "ACTIVE", null));
        applyTenantStatus.execute(tenantEvent("SCHEDULE", 4, 3, "ACTIVE", stopAt(4, "PAUSED", START)));
        assertThat(notices()).isEmpty();

        TenantStatusUpdate applied = tenantEvent("APPLY", 5, 5, "PAUSED", null);
        applyTenantStatus.execute(applied);
        applyTenantStatus.execute(applied);

        assertThat(snapshot())
                .containsEntry("current_status", "PAUSED")
                .containsEntry("is_rental_allowed", false)
                .containsEntry("reservation_no", null)
                .containsEntry("notified_applied_no", 5L);
        assertThat(notices()).extracting(OutboxEvents.Saved::messageKey).containsExactly("U1", "U2");
        OutboxEvents.Saved notice = notices().getFirst();
        assertThat(notice.topic()).isEqualTo("001.rental.notification-requested");
        assertThat(notice.payload().get("alertType").asString()).isEqualTo("TENANT_STOPPED");
        assertThat(notice.payload().get("targetUserId").asString()).isEqualTo("U1");
        assertThat(notice.payload().get("priority").asString()).isEqualTo("BULK");
        assertThat(notice.payload().get("causeId").asString()).isEqualTo("001-R1:TENANT_STOPPED:5");
        assertThat(notice.payload().get("businessId").asString()).isEqualTo("001-R1");
        assertThat(notice.payload().get("occurredAt").asString()).isEqualTo("2026-12-24T09:00:00+09:00");
        assertThat(notice.payload().get("validUntil").asString()).isEqualTo("2026-12-27T09:00:00+09:00");
        assertThat(notice.payload().get("params").get("tenantStatus").asString())
                .isEqualTo("PAUSED");
        assertThat(notice.payload().get("params").get("appliedNo").asLong()).isEqualTo(5);
        assertThat(fixture.count("notice_sent WHERE notice_type = 'TENANT_STOPPED'"))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-RNT-28 5단계 활성으로 바뀐 적용 확정에는 알리지 않는다")
    void staysQuietWhenActive() {
        fixture.addRental("001-R1", "001-000001", "U1", "RIDING");

        applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "ACTIVE", null));

        assertThat(notices()).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-28 E1 같은 변경이 다시 오면 사본과 알림은 그대로 두고 그 번호로 회신만 다시 보낸다")
    void repliesAgain() {
        TenantStatusUpdate schedule = tenantEvent("SCHEDULE", 4, 3, "ACTIVE", stopAt(4, "PAUSED", TOMORROW));
        applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "ACTIVE", null));
        applyTenantStatus.execute(schedule);
        applyTenantStatus.execute(tenantEvent("CANCEL", 5, 3, "ACTIVE", null));

        assertThat(applyTenantStatus.execute(schedule)).isFalse();

        assertThat(snapshot()).containsEntry("reservation_no", null).containsEntry("latest_change_no", 5L);
        assertThat(savedNumbers()).containsExactly(3L, 4L, 5L, 4L);
        OutboxEvents.Saved reply =
                OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-13").getLast();
        assertThat(reply.topic()).isEqualTo("001.rental.tenant-status-saved");
        assertThat(reply.messageKey()).isEqualTo("001");
        assertThat(reply.payload()).isEqualTo(json("{\"savedChangeNo\":4,\"savedAt\":\"2026-12-24T09:00:00+09:00\"}"));
    }

    @Test
    @DisplayName("F-RNT-28 E2 처리하다 실패하면 사본, 알림, 회신을 모두 되돌리고, 다시 받으면 한 번씩만 보낸다")
    void rollsBackTogether() {
        fixture.addRental("001-R1", "001-000001", "U1", "RIDING");
        TenantStatusUpdate applied = tenantEvent("APPLY", 5, 5, "PAUSED", null);

        assertThatIllegalStateException()
                .isThrownBy(() -> transaction.executeWithoutResult(tx -> {
                    applyTenantStatus.execute(applied);
                    throw new IllegalStateException("저장 실패");
                }));
        assertThat(fixture.count("tenant_snapshot")).isZero();
        assertThat(fixture.count("notice_sent")).isZero();
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();

        applyTenantStatus.execute(applied);
        assertThat(notices()).hasSize(1);
        assertThat(savedNumbers()).containsExactly(5L);
    }

    @Test
    @DisplayName("F-RNT-28 E3 적용 시각이 지난 뒤 온 예정 등록도 예정으로만 저장한다. 현재 상태와 알림은 적용 확정 때 바꾼다")
    void savesLateSchedule() {
        fixture.addRental("001-R1", "001-000001", "U1", "RIDING");
        applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "ACTIVE", null));

        applyTenantStatus.execute(tenantEvent("SCHEDULE", 4, 3, "ACTIVE", stopAt(4, "PAUSED", START.minusHours(1))));

        assertThat(snapshot()).containsEntry("current_status", "ACTIVE").containsEntry("scheduled_status", "PAUSED");
        assertThat(notices()).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-28 E4 적용 확정이 예정 등록보다 먼저 오면 그대로 반영하고, 뒤에 온 예정 등록은 버린다")
    void ignoresOldSchedule() {
        applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "ACTIVE", null));
        applyTenantStatus.execute(tenantEvent("APPLY", 5, 5, "PAUSED", null));

        assertThat(applyTenantStatus.execute(tenantEvent("SCHEDULE", 4, 3, "ACTIVE", stopAt(4, "PAUSED", START))))
                .isFalse();

        assertThat(snapshot()).containsEntry("current_status", "PAUSED").containsEntry("reservation_no", null);
    }

    @Test
    @DisplayName("F-RNT-28 E5 놓친 예약을 교체하거나 취소하는 변경은 새 예정이나 예정 없음으로 둔다")
    void replacesUnknownReservation() {
        applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "ACTIVE", null));

        applyTenantStatus.execute(tenantEvent("REPLACE", 5, 3, "ACTIVE", stopAt(5, "PAUSED", TOMORROW)));
        assertThat(snapshot()).containsEntry("reservation_no", 5L);

        applyTenantStatus.execute(tenantEvent("CANCEL", 8, 3, "ACTIVE", null));
        assertThat(snapshot()).containsEntry("reservation_no", null).containsEntry("latest_change_no", 8L);
    }

    @Test
    @DisplayName("F-RNT-28 E6 다음 예정보다 늦게 온 적용 확정은 현재 상태와 알림만 처리하고 더 최신인 예정은 둔다")
    void keepsNewerSchedule() {
        fixture.addRental("001-R1", "001-000001", "U1", "RIDING");
        applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "ACTIVE", null));
        applyTenantStatus.execute(tenantEvent("SCHEDULE", 6, 5, "PAUSED", stopAt(6, "ENDED", TOMORROW)));
        assertThat(snapshot()).containsEntry("current_status", "ACTIVE");

        assertThat(applyTenantStatus.execute(tenantEvent("APPLY", 5, 5, "PAUSED", null)))
                .isTrue();

        assertThat(snapshot())
                .containsEntry("current_status", "PAUSED")
                .containsEntry("applied_no", 5L)
                .containsEntry("latest_change_no", 6L)
                .containsEntry("reservation_no", 6L);
        assertThat(notices()).hasSize(1);
        assertThat(savedNumbers()).containsExactly(3L, 6L, 5L);
    }

    @Test
    @DisplayName("ERD 3.30 사본이 없으면 적용 확정이 아니어도 이벤트에 담긴 현재 상태로 첫 행을 만든다")
    void createsFromAnyChange() {
        applyTenantStatus.execute(tenantEvent("SCHEDULE", 4, 3, "ACTIVE", stopAt(4, "PAUSED", TOMORROW)));

        assertThat(snapshot())
                .containsEntry("current_status", "ACTIVE")
                .containsEntry("applied_no", 3L)
                .containsEntry("latest_change_no", 4L)
                .containsEntry("reservation_no", 4L);
    }

    @Test
    @DisplayName("F-RNT-26 4단계 원본에 물은 상태는 바뀐 때만 회신하고, 정리 완료 시각은 번호가 같아도 저장한다")
    void savesCleanup() {
        TenantStatusUpdate ended = source(7, "ENDED", null);
        assertThat(applyTenantStatus.execute(ended)).isTrue();
        assertThat(applyTenantStatus.execute(ended)).isFalse();
        assertThat(savedNumbers()).containsExactly(7L);

        assertThat(applyTenantStatus.execute(source(7, "ENDED", TOMORROW))).isFalse();

        assertThat(fixture.count("tenant_snapshot WHERE cleanup_completed_at = '2026-12-25T09:00:00+09:00'"))
                .isOne();
        assertThat(savedNumbers()).containsExactly(7L);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-28 5단계 첫 사본과 적용 확정을 두 pod가 함께 받아도 알림은 이용자마다 한 번이다")
    void notifiesOnce() {
        fixture.addRental("001-R1", "001-000001", "U1", "RIDING");
        TenantStatusUpdate applied = tenantEvent("APPLY", 5, 5, "PAUSED", null);

        var outcomes = ConcurrentCalls.twice(() -> applyTenantStatus.execute(applied));

        assertThat(outcomes).extracting(outcome -> outcome.value()).containsExactlyInAnyOrder(true, false);
        assertThat(notices()).hasSize(1);
        assertThat(savedNumbers()).containsExactly(5L, 5L);
    }

    private static TenantStatusUpdate source(long appliedNo, String status, OffsetDateTime cleanupCompletedAt) {
        return TenantStatusUpdate.fromSource(
                appliedNo, TenantStatusUpdate.applied(appliedNo, status, START, false), null, cleanupCompletedAt);
    }

    private Map<String, Object> snapshot() {
        return fixture.row("SELECT * FROM tenant_snapshot");
    }

    private List<OutboxEvents.Saved> notices() {
        return OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-07");
    }

    private List<Long> savedNumbers() {
        return OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-13").stream()
                .map(event -> event.payload().get("savedChangeNo").asLong())
                .toList();
    }
}
