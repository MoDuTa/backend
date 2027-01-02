package com.moduta.bike.application;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.bike.domain.*;
import com.moduta.common.testsupport.IntegrationTest;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@IntegrationTest
@SpringBootTest
class RestrictionIntegrationTest {
    @Autowired
    BikeRestrictions ops;

    @Autowired
    BikeWriteRepository repo;

    @Autowired
    ApplyRestriction restrict;

    String center = "", intake = "", no = "", actor = "";

    @BeforeEach
    void setup() {
        center = ops.id();
        intake = ops.id();
        actor = ops.id();
        var bike = repo.insert(ops.id(), ops.region(), BikeType.STANDARD, actor, ops.id());
        no = bike.bikeNo();
        ops.db
                .sql(
                        "insert into maintenance_center(center_id,center_name,address,latitude,longitude) values(?,?,'서울',37,127)")
                .params(center, center)
                .update();
        ops.db
                .sql("insert into repair_task(intake_id,bike_id,center_id,received_at) values(?,?,?,now())")
                .params(intake, bike.bikeId(), center)
                .update();
    }

    void assign(String type, int seq) {
        restrict.execute(ops.json
                .createObjectNode()
                .put("bikeNo", no)
                .put("reasonType", type)
                .put("action", "SET")
                .put("setSeq", seq)
                .put("occurredAt", ops.changes.now().toString()));
    }

    @Test
    @DisplayName("F-BIK-06 같거나 더 작은 순번은 자전거 버전을 올리지 않는다")
    void ordering() {
        assign("FIELD_FAULT", 2);
        int before = count("outbox_event");

        assign("FIELD_FAULT", 1);
        assign("FIELD_FAULT", 2);
        assertThat(count("outbox_event")).isEqualTo(before + 1);

        assertThat(ops.db
                        .sql("select bike_version from bike where bike_no=?")
                        .param(no)
                        .query(Long.class)
                        .single())
                .isEqualTo(2L);
    }

    @Test
    @DisplayName("F-BIK-06 단말 확인 해제와 늦은 지정이 섞여도 점검 사유를 지우지 않는다")
    void clearDevice() {
        assign("LTE_FAULT", 1);
        assign("FIELD_FAULT", 1);
        var clear = ops.json
                .createObjectNode()
                .put("bikeNo", no)
                .put("reasonType", "LTE_FAULT")
                .put("action", "CLEAR")
                .put("setSeq", 2)
                .put("occurredAt", ops.changes.now().toString());
        restrict.execute(clear);
        assign("LTE_FAULT", 1);
        assertThat(ops.db
                        .sql("select operation_status from bike where bike_no=?")
                        .param(no)
                        .query(String.class)
                        .single())
                .isEqualTo("INSPECTION");
        assertThat(ops.db
                        .sql("select count(*) from bike_reason where reason_state='ACTIVE'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    int count(String table) {
        return ops.db.sql("select count(*) from " + table).query(Integer.class).single();
    }

    void change(String type, String action, int seq, String basis, String time) {
        restrict.execute(ops.json
                .createObjectNode()
                .put("bikeNo", no)
                .put("reasonType", type)
                .put("action", action)
                .put("basisId", basis)
                .put("setSeq", seq)
                .put("occurredAt", time));
    }

    @Test
    @DisplayName("F-BIK-06 지정 시각 보존과 LTE 선해제 이력")
    void history() {
        var now = ops.changes.now();
        change("LTE_FAULT", "CLEAR", 2, "", now.toString());
        assertThat(count("reason_change where outcome='SEQ_ONLY'")).isOne();
        change("FIELD_FAULT", "SET", 1, "", "2026-01-01T00:00:00Z");
        assign("FIELD_FAULT", 2);
        assertThat(count("bike_reason where assigned_at='2026-01-01T00:00:00Z'"))
                .isOne();
    }

    @Test
    @DisplayName("F-BIK-06 E2 미회수 근거별 순번과 잘못된 해제 경보 중복 방지")
    void basis() {
        var time = ops.changes.now().toString();
        String a = ops.id(), b = ops.id();
        change("UNRECOVERED", "CLEAR", 2, a, time);
        change("UNRECOVERED", "SET", 1, a, time);
        change("UNRECOVERED", "CLEAR", 2, a, time);
        change("UNRECOVERED", "SET", 1, b, time);
        assign("BAD_SIGNATURE", 1);
        for (int i = 0; i < 2; i++) {
            change("BAD_SIGNATURE", "CLEAR", 2, "", time);
            change("UNRECOVERED", "CLEAR", 3, "", time);
        }
        assertThat(count("bike_reason where reason_state='ACTIVE'")).isEqualTo(2);
        assertThat(count("ops_alert where alert_type='INVALID_RELEASE'")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-BIK-06 E3 입고 전 신고와 입고 시각 신고 구분")
    void boundary() {
        ops.db
                .sql(
                        "update repair_task set received_at='2026-01-01T00:00:00Z',task_status='COMPLETED',completed_at=now()")
                .update();
        change("FIELD_FAULT", "SET", 1, "", "2025-12-31T23:59:59Z");
        assertThat(count("reason_change where outcome='SEQ_ONLY'")).isOne();
        change("FIELD_FAULT", "SET", 2, "", "2026-01-01T00:00:00Z");
        assertThat(count("bike_reason where reason_state='ACTIVE'")).isOne();
    }

    @Test
    @DisplayName("F-BIK-06 E4 미등록 경보 중복 방지")
    void unknown() {
        no = ops.region() + "-999999";
        assign("FIELD_FAULT", 1);
        assign("FIELD_FAULT", 1);
        assertThat(count("ops_alert where alert_type='UNKNOWN_BIKE'")).isOne();
    }

    @Autowired
    com.moduta.bike.infra.event.RestrictionListener listener;

    @Test
    @DisplayName("F-BIK-06 같은 이벤트 ID의 재통지도 현재 사본을 재발행한다")
    void replayEvent() {
        var now = java.time.OffsetDateTime.now();
        var data = ops.json
                .createObjectNode()
                .put("bikeNo", no)
                .put("reasonType", "FIELD_FAULT")
                .put("action", "SET")
                .put("setSeq", 1)
                .put("occurredAt", now.toString());
        var event = new com.moduta.common.event.EventEnvelope(
                java.util.UUID.randomUUID(), "EV-RNT-10", 1, now, ops.region(), data);
        listener.handle(event);
        int before = count("outbox_event");
        listener.handle(event);
        assertThat(count("outbox_event")).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("F-BIK-06 LTE 연속 선해제는 순번만 기록하고 실제 해제만 적용한다")
    void repeatedRelease() {
        var at = ops.changes.now().toString();
        change("LTE_FAULT", "CLEAR", 1, "", at);
        change("LTE_FAULT", "CLEAR", 2, "", at);
        change("LTE_FAULT", "SET", 1, "", at);
        assertThat(count("reason_change where outcome='SEQ_ONLY' and state_after='INACTIVE'"))
                .isEqualTo(2);
        change("LTE_FAULT", "SET", 3, "", at);
        change("LTE_FAULT", "CLEAR", 4, "", at);
        assertThat(count("reason_change where applied_seq=4 and outcome='APPLIED' and state_after='INACTIVE'"))
                .isOne();
    }
}
