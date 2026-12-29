package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.page.CursorCodec;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** F-BIK-04 자전거 정비 처리. */
@Service
@RequiredArgsConstructor
public class RepairTasks {
    private final BikeRestrictions ops;
    private final CursorCodec cursors;

    public record Position(OffsetDateTime at, String id) {}

    public record Reason(String reasonType, @Nullable String basisId, OffsetDateTime assignedAt, long appliedSeq) {}

    public record Task(
            String intakeId,
            String centerId,
            String bikeNo,
            OffsetDateTime receivedAt,
            List<Reason> inspectionReasons) {}

    public record Status(
            String intakeId,
            String taskStatus,
            boolean canSubmit,
            boolean requiresReview,
            @Nullable String latestSubmissionId,
            @Nullable String latestResult,
            @Nullable String latestRejectionReason,
            @Nullable OffsetDateTime resolvedAt,
            @Nullable OffsetDateTime evidenceClosedAt) {}

    static OffsetDateTime kst(OffsetDateTime at) {
        return at.withOffsetSameInstant(ZoneOffset.ofHours(9));
    }

    List<Reason> reasons(String bike, boolean all) {
        return ops.db
                .sql(
                        "select reason_type,basis_id,assigned_at,last_seq from bike_reason where bike_id=? and reason_state='ACTIVE' and (? or reason_type<>'LTE_FAULT') order by reason_type,basis_id")
                .params(bike, all)
                .query((r, i) -> new Reason(
                        r.getString(1), r.getString(2), kst(r.getObject(3, OffsetDateTime.class)), r.getLong(4)))
                .list();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Task> execute(String center, @Nullable String cursor, int size) {
        BikeNumber.requireRequestKey(center);
        if (size < 1 || size > 100) throw new BusinessException(BIK_INVALID_REQUEST);
        if (!ops.db
                .sql("select exists(select from maintenance_center where center_id=?)")
                .param(center)
                .query(Boolean.class)
                .single()) throw new BusinessException(BIK_NOT_FOUND);
        Object[] filter = {"API-BIK-08", ops.region(), center, size};
        var after = cursors.decode(cursor, Position.class, filter);
        var rows = ops.db
                .sql("""
 select t.intake_id,b.bike_no,t.received_at,t.bike_id from repair_task t join bike b using(bike_id)
 where center_id=? and task_status='READY' and evidence_closed_at is null and (received_at,intake_id)>(?,?)
 order by received_at,intake_id limit ?
 """)
                .params(
                        center,
                        after == null ? OffsetDateTime.MIN : after.at(),
                        after == null ? "" : after.id(),
                        size + 1)
                .query((r, i) -> new Task(
                        r.getString(1),
                        center,
                        r.getString(2),
                        kst(r.getObject(3, OffsetDateTime.class)),
                        reasons(r.getString(4), false)))
                .list();
        var page = rows.stream().limit(size).toList();
        return PageResponse.of(
                page,
                rows.size() > size
                        ? cursors.encode(
                                new Position(
                                        page.getLast().receivedAt(),
                                        page.getLast().intakeId()),
                                filter)
                        : null,
                size);
    }

    public Status execute(String id) {
        BikeNumber.requireRequestKey(id);
        return ops.db
                .sql("""
 select task_status,evidence_closed_at,submission_id,result_code,result_snapshot->>'rejectionReason',resolved_at
 from repair_task t left join lateral (select * from repair_submission where intake_id=t.intake_id
 order by resolved_at desc nulls first,submission_id desc limit 1) s on true where t.intake_id=?
 """)
                .param(id)
                .query((r, i) -> {
                    var closed = r.getObject(2, OffsetDateTime.class);
                    var resolved = r.getObject(6, OffsetDateTime.class);
                    String status = closed == null ? r.getString(1) : "EVIDENCE_CLOSED";
                    boolean ready = status.equals("READY"),
                            review =
                                    ready
                                            && Set.of("BIKE_NOT_REGISTERED", "RENTAL_REQUEST_ERROR")
                                                    .contains(Objects.toString(r.getString(5), ""));
                    return new Status(
                            id,
                            status,
                            ready && !review,
                            review,
                            r.getString(3),
                            r.getString(4),
                            r.getString(5),
                            resolved == null ? null : kst(resolved),
                            closed == null ? null : kst(closed));
                })
                .optional()
                .orElseThrow(() -> new BusinessException(BIK_NOT_FOUND));
    }
}
