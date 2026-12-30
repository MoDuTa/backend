package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.application.port.CompleteRepair;
import com.moduta.bike.domain.*;
import com.moduta.bike.domain.copy.TenantBikeRepository;
import com.moduta.common.core.error.*;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** F-BIK-04 자전거 정비 처리. */
@Service
@RequiredArgsConstructor
public class SubmitRepair {
    private final BikeRestrictions ops;
    private final RepairTasks tasks;
    private final BikeWriteRepository bikes;
    private final TenantBikeRepository tenant;
    private final TransactionTemplate tx;
    private final CompleteRepair rental;

    public record Selection(String reasonType, @Nullable String basisId, long appliedSeq) {}

    public record Request(
            String submissionId,
            @Nullable String reviewedSubmissionId,
            String bikeNo,
            String centerId,
            String repairNote,
            @Nullable List<Selection> resolvedReasons) {}

    private record Attempt(String id, String no, String repair, long version, int count) {}

    private record Selected(String key, long seq, boolean eligible) {}

    private static BusinessException conflict() {
        return new BusinessException(BIK_SUBMISSION_CONFLICT);
    }

    private static BusinessException invalid() {
        return new BusinessException(BIK_INVALID_SELECTION);
    }

    public JsonNode execute(String intake, String actor, Request req) {
        BikeNumber.requireRequestKey(intake);
        if (req.submissionId == null
                || req.centerId == null
                || req.bikeNo == null
                || req.repairNote == null
                || req.repairNote.isBlank()) throw new BusinessException(BIK_INVALID_REQUEST);
        BikeNumber.requireRequestKey(req.submissionId);
        BikeNumber.requireRequestKey(req.centerId);
        BikeNumber.requireNumber(req.bikeNo);
        if (req.reviewedSubmissionId != null) BikeNumber.requireRequestKey(req.reviewedSubmissionId);
        Map<String, Selection> unique = new TreeMap<>();
        if (req.resolvedReasons != null)
            for (var s : req.resolvedReasons) {
                if (s == null
                        || s.reasonType == null
                        || s.appliedSeq < 1
                        || s.reasonType.equals("LTE_FAULT")
                        || s.reasonType.equals("UNRECOVERED") != (s.basisId != null)
                        || (s.basisId != null && (s.basisId.isBlank() || s.basisId.length() > 40))
                        || unique.put(s.reasonType + ":" + Objects.toString(s.basisId, ""), s) != null) throw invalid();
            }
        String body = ops.json.writeValueAsString(Arrays.asList(
                intake, req.bikeNo, req.centerId, req.repairNote, req.reviewedSubmissionId, unique.values()));
        Attempt call = tx.execute(t -> Optional.ofNullable(start(intake, actor, req, body, unique.values())))
                .orElse(null);
        if (call != null) send(call);
        return result(req.submissionId);
    }

    private @Nullable Attempt start(
            String intake, String actor, Request req, String body, Collection<Selection> choices) {
        var db = ops.db;
        String id = req.submissionId;
        db.sql("select pg_advisory_xact_lock(hashtext(?))")
                .param(id)
                .query((r, i) -> true)
                .single();
        String hash = db.sql("select encode(sha256(convert_to(?,'UTF8')),'hex')")
                .param(body)
                .query(String.class)
                .single();
        if (db.sql("select submitted_by,request_hash from repair_submission where submission_id=?")
                .param(id)
                .query((r, i) -> {
                    if (!actor.equals(r.getString(1))) throw new BusinessException(BIK_ACCESS_DENIED);
                    if (!hash.equals(r.getString(2))) throw conflict();
                    return true;
                })
                .optional()
                .isPresent()) return null;
        tenant.lockForRegistration();
        String bike = lock(intake, req.bikeNo, req.centerId);
        var status = tasks.execute(intake);
        if (!status.taskStatus().equals("READY")
                || !Objects.equals(
                        req.reviewedSubmissionId, status.requiresReview() ? status.latestSubmissionId() : null))
            throw conflict();
        List<Selected> selected = new ArrayList<>();
        for (var s : choices)
            selected.add(db.sql("""
 select b.reason_id,b.last_seq=? and b.reason_state='ACTIVE' from bike_reason b join reason_change c using(reason_id)
 where b.bike_id=? and b.reason_type=? and coalesce(b.basis_id,'')=? and c.applied_seq=? and c.source_kind='RENTAL'
 and c.state_after='ACTIVE' and b.reason_state in ('ACTIVE','CORRECTED')
 """)
                    .params(s.appliedSeq, bike, s.reasonType, Objects.toString(s.basisId, ""), s.appliedSeq)
                    .query((r, i) -> new Selected(r.getString(1), s.appliedSeq, r.getBoolean(2)))
                    .optional()
                    .orElseThrow(SubmitRepair::invalid));
        int active = tasks.reasons(bike, false).size();
        if (active > 0 && choices.isEmpty()) throw invalid();
        boolean partial = active > selected.stream().filter(Selected::eligible).count();
        var now = ops.changes.now();
        long version = db.sql("select bike_version from bike where bike_id=?")
                .param(bike)
                .query(Long.class)
                .single();
        String number = partial
                ? ""
                : ops.region() + "-"
                        + db.sql("select nextval('repair_no_seq')")
                                .query(Long.class)
                                .single();
        db.sql("""
 insert into repair_submission(submission_id,intake_id,reviewed_submission_id,submitted_by,submitted_at,repair_note,request_hash,repair_no,initial_bike_version,first_requested_at,next_retry_at,result_code,resolved_at,result_snapshot)
 values(?,?,?,?,?,?,?,nullif(?,''),?,?,?,?,?,cast(? as jsonb))
 """)
                .param(id)
                .param(intake)
                .param(req.reviewedSubmissionId)
                .param(actor)
                .param(now)
                .param(req.repairNote)
                .param(hash)
                .param(number)
                .param(partial ? null : version)
                .param(partial ? null : now)
                .param(partial ? null : now.plusSeconds(30))
                .param(partial ? "PARTIAL" : null)
                .param(partial ? now : null)
                .param(partial ? "{}" : null)
                .update();
        for (var s : selected)
            db.sql("insert into submission_reason(submission_id,reason_id,selected_seq,is_eligible) values(?,?,?,?)")
                    .params(id, s.key, s.seq, s.eligible)
                    .update();
        if (partial) {
            finish(id, bike, req.bikeNo, "PARTIAL", null);
            return null;
        }
        db.sql("update repair_task set task_status='PROCESSING' where intake_id=?")
                .param(intake)
                .update();
        return new Attempt(id, req.bikeNo, number, version, 0);
    }

    private String lock(String intake, String no, String center) {
        var row = ops.db
                .sql("select bike_no,t.center_id from repair_task t join bike b using(bike_id) where intake_id=?")
                .param(intake)
                .query((r, i) -> List.of(r.getString(1), r.getString(2)))
                .optional()
                .orElseThrow(() -> new BusinessException(BIK_NOT_FOUND));
        if (!row.equals(List.of(no, center))) throw new BusinessException(BIK_TASK_MISMATCH);
        String bike = bikes.lock(no).orElseThrow().bikeId();
        ops.db
                .sql("select intake_id from repair_task where intake_id=? for update")
                .param(intake)
                .query(String.class)
                .single();
        return bike;
    }

    private JsonNode result(String id) {
        return ops.db
                .sql("""
 select coalesce(result_snapshot,jsonb_build_object('submissionId',submission_id,'repairNo',repair_no,'status',task_status,'retryReason',retry_reason))::text
 from repair_submission join repair_task using(intake_id) where submission_id=?
 """)
                .param(id)
                .query((r, i) -> ops.json.readTree(r.getString(1)))
                .single();
    }

    private void finish(String id, String bike, String no, String status, @Nullable String reason) {
        var db = ops.db;
        var now = ops.changes.now();
        if (reason == null) {
            var released = db.sql("""
 update bike_reason b set reason_state='INACTIVE',assigned_at=null from submission_reason s where b.reason_id=s.reason_id and s.submission_id=? and s.is_eligible and b.reason_state='ACTIVE' and b.last_seq=s.selected_seq returning b.reason_id,b.reason_type
 """)
                    .param(id)
                    .query((r, i) -> List.of(r.getString(1), r.getString(2)))
                    .list();
            for (var row : released) {
                db.sql("update submission_reason set is_released=true where submission_id=? and reason_id=?")
                        .params(id, row.get(0))
                        .update();
                db.sql("""
 insert into reason_change(change_id,reason_id,applied_seq,source_kind,action_code,occurred_at,outcome,state_after,submission_id)
 select ?,reason_id,selected_seq,'REPAIR','RELEASE',?,'APPLIED','INACTIVE',submission_id from submission_reason where submission_id=? and reason_id=?
 """).params(ops.id(), now, id, row.get(0)).update();
                if (row.get(1).equals("BREAKDOWN_REPORT"))
                    ops.cleared(
                            id,
                            no,
                            RepairTasks.kst(db.sql("select submitted_at from repair_submission where submission_id=?")
                                    .param(id)
                                    .query(OffsetDateTime.class)
                                    .single()),
                            now);
            }
            if (!released.isEmpty()) ops.publish(bike, no, now);
        }
        boolean done = status.equals("COMPLETED"), closed = !done && tenant.blocked();
        var data = ops.json
                .createObjectNode()
                .put("submissionId", id)
                .put("status", status)
                .put("resolvedAt", now.toString())
                .put("rejectionReason", reason)
                .put(
                        "operationStatus",
                        db.sql("select operation_status from bike where bike_id=?")
                                .param(bike)
                                .query(String.class)
                                .single());
        data.set("remainingReasons", ops.json.valueToTree(tasks.reasons(bike, true)));
        db.sql("""
 update repair_submission set result_code=?,resolved_at=?,result_snapshot=cast(? as jsonb)||jsonb_build_object('repairNo',repair_no),next_retry_at=null,retry_reason=null where submission_id=?
 """).params(status, now, data.toString(), id).update();
        db.sql("""
 update repair_task set task_status=?,completed_at=?,evidence_closed_at=?,handover_ref=case when ? then intake_id end where intake_id=(select intake_id from repair_submission where submission_id=?)
 """)
                .param(done ? "COMPLETED" : "READY")
                .param(done ? now : null)
                .param(closed ? now : null)
                .param(closed)
                .param(id)
                .update();
    }

    private void send(Attempt a) {
        String response = "NO_REPLY";
        try {
            var data = rental.complete(a.no, a.repair, new CompleteRepair.Body(a.repair, a.version))
                    .path("data");
            String code = data.path("rejectCode").asString("");
            if (data.path("isFinal").isBoolean()) {
                boolean last = data.path("isFinal").asBoolean();
                if (last && data.path("result").asString("").equals("APPLIED")) response = "APPLIED";
                if (data.path("result").asString("").equals("REJECTED")
                        && (last
                                        ? Set.of("NOT_IN_MAINTENANCE", "BIKE_NOT_REGISTERED")
                                        : Set.of("KEY_PENDING", "LIMIT_PENDING"))
                                .contains(code)) response = code;
            }
        } catch (RemoteCallException ex) {
            if ((Integer.valueOf(400).equals(ex.getStatus()) && ex.hasCode("RNT_INVALID_REQUEST"))
                    || (Integer.valueOf(409).equals(ex.getStatus()) && ex.hasCode("RNT_REQUEST_CONFLICT")))
                response = "RENTAL_REQUEST_ERROR";
        } catch (org.springframework.web.client.RestClientException ex) {
            response = "NO_REPLY";
        }
        String outcome = response;
        tx.executeWithoutResult(t -> resolve(a, outcome));
    }

    private void resolve(Attempt a, String code) {
        tenant.lockForRegistration();
        String bike = bikes.lock(a.no).orElseThrow().bikeId();
        var db = ops.db;
        var first = db.sql(
                        "select first_requested_at from repair_submission where submission_id=? and retry_count=? and result_code is null for update")
                .params(a.id, a.count)
                .query(OffsetDateTime.class)
                .optional();
        if (first.isEmpty()) return;
        if (code.equals("APPLIED")) {
            finish(a.id, bike, a.no, "COMPLETED", null);
            return;
        }
        if (Set.of("NOT_IN_MAINTENANCE", "BIKE_NOT_REGISTERED", "RENTAL_REQUEST_ERROR")
                .contains(code)) {
            if (code.equals("BIKE_NOT_REGISTERED")) ops.alert("UNKNOWN_BIKE", a.repair, null, 0, false);
            if (code.equals("RENTAL_REQUEST_ERROR")) ops.alert("REPAIR_DELAY", a.repair, null, 0, false);
            finish(a.id, bike, a.no, "REJECTED", code);
            return;
        }
        var now = ops.changes.now();
        if (code.equals("KEY_PENDING")) ops.events.changed(a.no, now);
        if (!first.get().plusHours(1).isAfter(now)) ops.alert("REPAIR_DELAY", a.repair, null, 0, false);
        int delay = switch (a.count) {
            case 0 -> 1;
            case 1 -> 5;
            case 2 -> 30;
            case 3 -> 300;
            default -> 600;
        };
        db.sql("update repair_submission set retry_reason=?,next_retry_at=? where submission_id=?")
                .params(code, now.plusSeconds(delay), a.id)
                .update();
        db.sql(
                        "update repair_task set task_status=? where intake_id=(select intake_id from repair_submission where submission_id=?)")
                .params(code.equals("NO_REPLY") ? "VERIFYING" : "PROCESSING", a.id)
                .update();
    }

    public void retry() {
        var ids = ops.db
                .sql(
                        "select submission_id from repair_submission where next_retry_at<=now() order by next_retry_at limit 20")
                .query(String.class)
                .list();
        for (String id : ids) {
            var a = tx.execute(t -> Optional.ofNullable(claim(id))).orElse(null);
            if (a != null) send(a);
        }
    }

    private @Nullable Attempt claim(String id) {
        tenant.lockForRegistration();
        var db = ops.db;
        String no = db.sql(
                        "select bike_no from repair_submission join repair_task using(intake_id) join bike using(bike_id) where submission_id=?")
                .param(id)
                .query(String.class)
                .single();
        String bike = bikes.lock(no).orElseThrow().bikeId();
        var attempt = db.sql("""
 update repair_submission set next_retry_at=now()+interval '30 seconds',retry_count=retry_count+1 where submission_id=? and next_retry_at<=now()
 returning repair_no,initial_bike_version,retry_count
 """)
                .param(id)
                .query((r, i) -> new Attempt(id, no, r.getString(1), r.getLong(2), r.getInt(3)))
                .optional();
        if (attempt.isPresent()
                && db.sql("""
 select exists(select from bike_reason b where bike_id=? and reason_state='ACTIVE' and reason_type<>'LTE_FAULT'
 and not exists(select from submission_reason s where s.reason_id=b.reason_id and s.submission_id=? and is_eligible and selected_seq=b.last_seq))
 and (select coalesce(retry_reason,'') in ('KEY_PENDING','LIMIT_PENDING') from repair_submission where submission_id=?)
 """).params(bike, id, id).query(Boolean.class).single()) {
            finish(id, bike, no, "PARTIAL", null);
            return null;
        }
        if (attempt.isPresent())
            db.sql("update repair_submission set retry_reason='NO_REPLY' where submission_id=?")
                    .param(id)
                    .update();
        return attempt.orElse(null);
    }
}
