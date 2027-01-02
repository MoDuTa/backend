package com.moduta.bike.application;

import com.moduta.bike.domain.*;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** F-BIK-06 점검·단말 확인 사유 적용. */
@Service
@RequiredArgsConstructor
public class ApplyRestriction {
    private final BikeRestrictions ops;
    private final BikeWriteRepository bikes;

    private record Reason(String id, long seq, String state) {}

    @Transactional
    public void execute(JsonNode data) {
        String no = data.path("bikeNo").asString("");
        String type = data.path("reasonType").asString("");
        String action = data.path("action").asString("");
        String basis = data.path("basisId").asString("");
        long seq = data.path("setSeq").asLong(0);
        var at = OffsetDateTime.parse(data.path("occurredAt").asString(""));
        boolean unrecovered = type.equals("UNRECOVERED"), set = action.equals("SET");
        if (!BikeNumber.isLocalNumber(no, ops.region())
                || !Set.of(
                                "BREAKDOWN_REPORT",
                                "FIELD_FAULT",
                                "BAD_SIGNATURE",
                                "COMM_FAULT",
                                "POST_RIDE_CHECK",
                                "UNRECOVERED",
                                "LTE_FAULT")
                        .contains(type)
                || (!set && !action.equals("CLEAR"))
                || !data.path("setSeq").isIntegralNumber()
                || seq < 1
                || basis.length() > 40
                || (!unrecovered && !basis.isEmpty())) throw new IllegalArgumentException("제한 요청 형식");
        var locked = bikes.lock(no);
        if (locked.isEmpty()) {
            ops.alert("UNKNOWN_BIKE", no, type, seq, false);
            return;
        }
        if (unrecovered && basis.isBlank()) {
            if (set) throw new IllegalArgumentException("미회수 근거 누락");
            ops.alert("INVALID_RELEASE", no, type, seq, true);
            return;
        }
        String bike = locked.get().bikeId();
        var old = ops.db
                .sql(
                        "select reason_id,last_seq,reason_state from bike_reason where bike_id=? and reason_type=? and coalesce(basis_id,'')=?")
                .params(bike, type, basis)
                .query((r, i) -> new Reason(r.getString(1), r.getLong(2), r.getString(3)))
                .optional()
                .orElseGet(() -> new Reason(ops.id(), 0, "INACTIVE"));
        if (seq < old.seq) return;
        var now = ops.changes.now();
        if (seq == old.seq) {
            ops.events.changed(no, now);
            return;
        }
        boolean stale = set
                && Set.of("BREAKDOWN_REPORT", "FIELD_FAULT").contains(type)
                && ops.db.sql("""
 select coalesce((select received_at>? from repair_task where bike_id=? and task_status='COMPLETED' order by completed_at desc,intake_id desc limit 1),false)
 """).params(at, bike).query(Boolean.class).single();
        String state = old.state;
        String outcome = "APPLIED";
        if (set) {
            if (stale || Set.of("CORRECTED", "RELEASED_FIRST").contains(old.state)) outcome = "SEQ_ONLY";
            else state = "ACTIVE";
        } else if (unrecovered) state = old.seq == 0 ? "RELEASED_FIRST" : "CORRECTED";
        else if (type.equals("LTE_FAULT")) {
            if (!old.state.equals("ACTIVE")) outcome = "SEQ_ONLY";
            state = "INACTIVE";
        } else {
            outcome = "INVALID_RELEASE";
            ops.alert("INVALID_RELEASE", no, type, seq, false);
        }
        ops.db
                .sql("""
 insert into bike_reason(reason_id,bike_id,reason_type,basis_id,last_seq,reason_state,assigned_at)
 values(?,?,?,nullif(?,''),?,?,case when ?='ACTIVE' then cast(? as timestamptz) end)
 on conflict(reason_id) do update set last_seq=excluded.last_seq,reason_state=excluded.reason_state,
 assigned_at=case when bike_reason.reason_state='ACTIVE' and excluded.reason_state='ACTIVE' then bike_reason.assigned_at when ?='APPLIED' then excluded.assigned_at else bike_reason.assigned_at end
 """)
                .params(old.id, bike, type, basis, seq, state, state, at, outcome)
                .update();
        ops.db
                .sql("""
 insert into reason_change(change_id,reason_id,applied_seq,source_kind,action_code,origin_ref,occurred_at,outcome,state_after)
 values(?,?,?,'RENTAL',?,nullif(?,''),?,?,?)
 """)
                .params(ops.id(), old.id, seq, set ? "ASSIGN" : "RELEASE", basis, at, outcome, state)
                .update();
        ops.publish(bike, no, now);
    }
}
