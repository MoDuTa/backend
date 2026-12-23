package com.moduta.bike.application;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.bike.application.port.TenantSource;
import com.moduta.bike.domain.BikeError;
import com.moduta.bike.domain.copy.TenantBikeRepository;
import com.moduta.bike.infra.event.TenantStatusListener;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.testsupport.IntegrationTest;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
class TenantBikeStatusIntegrationTest {
    private static final String AT = "2026-12-22T09:00:00+09:00";
    private static final String FUTURE = """
            {"reservationNo":8,"targetStatus":"ENDED","effectiveAt":"2100-01-01T09:00:00+09:00",
             "flags":{"isAssetRegistrationAllowed":false}}
            """;

    @Autowired
    ApplyTenantStatus apply;

    @Autowired
    TenantStatusListener listener;

    @Autowired
    ReconcileTenantStatus reconcile;

    @Autowired
    TenantStatusInput input;

    @Autowired
    TenantBikeRepository states;

    @Autowired
    BusinessNumbers numbers;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @MockitoBean
    TenantSource tenant;

    @Test
    @DisplayName("F-BIK-10 다음 종료 예약이 먼저 와도 늦은 운영 중지 확정을 반영하고 예약은 보존한다")
    void appliesOlderActualWhileKeepingNewestReservation() {
        apply.execute(input.source(source("ACTIVE", true, 3, 3, "null"), "001").update());
        var schedule = event("001", "SCHEDULE", 8, 3, "null", "ACTIVE", FUTURE, false);
        listener.handle(schedule);
        listener.handle(schedule);
        listener.handle(event("001", "APPLY", 4, 4, "3", "PAUSED", "null", false));
        listener.handle(event("001", "APPLY", 3, 3, "2", "ACTIVE", "null", false));
        var row = states.state().orElseThrow();
        assertThat(row.copy().current())
                .isNotNull()
                .extracting(s -> s.status().name())
                .isEqualTo("PAUSED");
        assertThat(row.copy().latestChangeNo()).isEqualTo(8);
        assertThat(row.copy().reservation())
                .isNotNull()
                .extracting(t -> t.reservationNo())
                .isEqualTo(8L);
        assertThat(states.blocked()).isFalse();
        assertThat(jdbc.sql("SELECT count(*) FROM processed_event")
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-BIK-10 E4 첫 예정은 현재 상태 없이 보존하고 원본 응답이 돌아오면 현재 상태를 합친다")
    void storesUnresolvedScheduleAndRecoversWithoutLosingIt() {
        when(tenant.status())
                .thenThrow(new BusinessException(BikeError.BIK_TENANT_UNAVAILABLE))
                .thenReturn(source("ACTIVE", true, 3, 8, FUTURE));
        listener.handle(event("001", "SCHEDULE", 8, 3, "null", "ACTIVE", FUTURE, false));
        var old = states.state().orElseThrow();
        assertThat(old.copy().current()).isNull();
        assertThat(old.recheck()).isTrue();
        assertThat(old.copy().reservation()).isNotNull();
        reconcile.execute(false);
        var verified = states.state().orElseThrow();
        assertThat(verified.copy().current())
                .isNotNull()
                .extracting(t -> t.appliedNo())
                .isEqualTo(3L);
        assertThat(verified.copy().reservation()).isEqualTo(old.copy().reservation());
        assertThat(verified.recheck()).isFalse();
        verify(tenant, times(2)).status();
    }

    @Test
    @DisplayName("F-BIK-10 E1 다른 지역 이벤트와 오래된 예정은 관할 최신 사본을 바꾸지 않는다")
    void ignoresOtherTenantAndOldReservation() {
        apply.execute(input.source(source("ACTIVE", true, 3, 3, "null"), "001").update());
        listener.handle(event("002", "APPLY", 11, 11, "3", "ENDED", "null", true));
        listener.handle(event("001", "SCHEDULE", 8, 3, "null", "ACTIVE", FUTURE, false));
        listener.handle(event(
                "001",
                "SCHEDULE",
                7,
                3,
                "null",
                "ACTIVE",
                FUTURE.replace("\"reservationNo\":8", "\"reservationNo\":7"),
                false));
        assertThat(states.state().orElseThrow().copy().latestChangeNo()).isEqualTo(8);
        assertThat(states.blocked()).isFalse();
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-BIK-10 예정 취소가 중간 예약을 못 받은 상태에서 도착해도 최신이면 예약을 비운다")
    void cancelsLatestWithoutMatchingOldReservation() {
        apply.execute(input.source(source("ACTIVE", true, 3, 3, "null"), "001").update());
        listener.handle(event("001", "SCHEDULE", 8, 3, "null", "ACTIVE", FUTURE, false));
        listener.handle(event("001", "CANCEL", 10, 3, "null", "ACTIVE", "null", false));
        var state = states.state().orElseThrow();
        assertThat(state.copy().latestChangeNo()).isEqualTo(10);
        assertThat(state.copy().reservation()).isNull();
        assertThat(state.recheck()).isFalse();
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-BIK-10 E3 실제 종료는 대기 정비 증빙만 한 번 마감하고 진행 중 작업은 유지한다")
    void endClosesOnlyWaitingRepairsAndKeepsBlock() {
        apply.execute(input.source(source("ACTIVE", true, 3, 3, "null"), "001").update());
        jdbc.sql("""
                INSERT INTO bike(bike_id,bike_no,bike_type) VALUES('bike-a','001-000111','STANDARD');
                INSERT INTO maintenance_center(center_id,center_name,address,latitude,longitude)
                    VALUES('center-1','센터','주소',37,127);
                INSERT INTO repair_task(intake_id,bike_id,center_id,received_at,task_status) VALUES
                    ('waiting','bike-a','center-1',now(),'READY'),
                    ('processing','bike-a','center-1',now(),'PROCESSING');
                """).update();
        var end = event("001", "APPLY", 7, 7, "3", "ENDED", "null", true);
        listener.handle(end);
        listener.handle(end);
        listener.handle(event("001", "APPLY", 9, 9, "7", "ACTIVE", "null", false));
        assertThat(states.blocked()).isTrue();
        assertThat(jdbc.sql("SELECT end_applied_no FROM registration_block")
                        .query(Long.class)
                        .single())
                .isEqualTo(7);
        assertThat(jdbc.sql("SELECT handover_ref FROM repair_task WHERE intake_id='waiting'")
                        .query(String.class)
                        .single())
                .isEqualTo("waiting");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM repair_task WHERE task_status='PROCESSING' AND evidence_closed_at IS NULL
                """).query(Integer.class).single()).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM bike").query(Integer.class).single())
                .isOne();
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-BIK-10 E4·E5 누락 대조가 실패하거나 원본이 뒤처지면 확인 필요 표시와 더 새 예약을 유지한다")
    void staleOrUnavailableSourceCannotConfirmNewerState() {
        apply.execute(input.source(source("ACTIVE", true, 3, 3, "null"), "001").update());
        when(tenant.status())
                .thenThrow(new BusinessException(BikeError.BIK_TENANT_UNAVAILABLE))
                .thenReturn(source("ACTIVE", true, 3, 3, "null"));
        listener.handle(event("001", "SCHEDULE", 8, 4, "null", "PAUSED", FUTURE, false));
        assertThat(states.state().orElseThrow().recheck()).isTrue();
        reconcile.execute(false);
        var kept = states.state().orElseThrow();
        assertThat(kept.copy().latestChangeNo()).isEqualTo(8);
        assertThat(kept.copy().reservation()).isNotNull();
        assertThat(kept.recheck()).isTrue();
    }

    @Test
    @DisplayName("F-BIK-01·10 기한 지난 종료 예정은 원본 등록만 막으며 실제 종료 이력은 만들지 않는다")
    void dueReservationIsNotActualTermination() {
        var past = FUTURE.replace("2100-01-01", "2026-12-22");
        var reply = input.source(source("ACTIVE", false, 3, 8, past), "001");
        assertThat(reply.registrationAllowed()).isFalse();
        apply.execute(reply.update());
        assertThat(states.blocked()).isFalse();
        assertThat(states.state().orElseThrow().copy().current())
                .isNotNull()
                .extracting(s -> s.flags())
                .isEqualTo(true);
    }

    @Test
    @DisplayName("F-BIK-10 동일 변경 번호의 상이한 예약은 보존하고 더 큰 실제 적용 번호는 반영한다")
    void conflictingSourceKeepsReservationAndUpdatesCurrent() {
        apply.execute(input.source(source("ACTIVE", true, 3, 8, FUTURE), "001").update());
        var previous = states.state().orElseThrow().copy().reservation();
        var changed = FUTURE.replace("2100-01-01", "2100-02-01");
        apply.execute(input.source(source("PAUSED", true, 4, 8, changed), "001").update());
        var snapshot = states.state().orElseThrow();
        assertThat(snapshot.recheck()).isTrue();
        assertThat(snapshot.copy().current().appliedNo()).isEqualTo(4);
        assertThat(snapshot.copy().reservation()).isEqualTo(previous);
        when(tenant.status()).thenReturn(source("PAUSED", true, 4, 8, FUTURE));
        reconcile.execute(false);
        assertThat(states.state().orElseThrow().recheck()).isFalse();
        assertThat(states.state().orElseThrow().copy().reservation()).isEqualTo(previous);
    }

    @Test
    @DisplayName("F-BIK-10 같은 변경 번호의 상충 이벤트는 예약을 되살리지 않고 재대조한다")
    void conflictingEventDoesNotReviveReservation() {
        apply.execute(input.source(source("ACTIVE", true, 3, 8, "null"), "001").update());
        when(tenant.status()).thenThrow(new BusinessException(BikeError.BIK_TENANT_UNAVAILABLE));
        listener.handle(event("001", "SCHEDULE", 8, 3, "null", "ACTIVE", FUTURE, false));
        var state = states.state().orElseThrow();
        assertThat(state.copy().reservation()).isNull();
        assertThat(state.recheck()).isTrue();
        verify(tenant).status();
    }

    private JsonNode source(String status, boolean allowed, int applied, int latest, String reservation) {
        return json.readTree("""
                {"tenantId":"001","operationStatus":"%s","appliedNo":%d,"latestChangeNo":%d,"appliedAt":"%s","checkedAt":"2026-12-23T12:00:00+09:00",
                 "flags":{"isAssetRegistrationAllowed":%s},"reservation":%s,"endedAt":null,"terminationType":null}
                """.formatted(status, applied, latest, AT, allowed, reservation));
    }

    private EventEnvelope event(
            String region,
            String type,
            int change,
            int applied,
            String previous,
            String status,
            String reservation,
            boolean ended) {
        var payload = json.readTree("""
                {"tenantId":"%s","changeType":"%s","changeNo":%d,"appliedNo":%d,
                 "previousAppliedNo":%s,"operationStatus":"%s","appliedAt":"%s",
                 "flags":{"isAssetRegistrationAllowed":%s},"reservation":%s,
                 "closedReservationNo":%s,"endedAt":%s,"terminationType":%s}
                """.formatted(
                        region,
                        type,
                        change,
                        applied,
                        previous,
                        status,
                        AT,
                        !ended,
                        reservation,
                        type.equals("CANCEL") ? "9" : "null",
                        ended ? "\"" + AT + "\"" : "null",
                        ended ? "\"NORMAL\"" : "null"));
        return new EventEnvelope(numbers.nextUuid(), "EV-TNT-02", 1, OffsetDateTime.parse(AT), region, payload);
    }
}
