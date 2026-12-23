package com.moduta.policy.application.terms;

import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.policy.application.terms.TermsChanges.Step;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-POL-05 약관 변경 원장, 감사 기록과 공지 요청 */
@Component
@RequiredArgsConstructor
class TermsLedger {
    private final JdbcClient jdbc;
    private final Outbox outbox;
    private final BusinessNumbers numbers;

    record Audit(
            String auditType,
            String actorId,
            String actorRole,
            @Nullable String actorTenantId,
            String apiId,
            String requestId,
            String documentType,
            @Nullable String tenantId,
            @Nullable String changeId,
            @Nullable String changeAction,
            @Nullable Long changeNo,
            @Nullable String versionId,
            @Nullable String reservationId,
            @Nullable String deniedReason) {}

    record Notice(
            String documentType,
            @Nullable String tenantId,
            @Nullable String tenantName,
            String reservationId,
            String versionId,
            long changeNo,
            String noticeAction,
            @Nullable String previousVersionId,
            @Nullable Instant effectiveAt,
            @Nullable String changeKind,
            @Nullable String summary,
            @Nullable String documentRef,
            @Nullable String removeReason) {}

    void record(Step step, long no, String actor, Instant now) {
        var p = step.plan();
        boolean first = p.reservation().isEmpty();
        var change = numbers.next();
        var action = TermsChanges.notice(step);
        boolean remove = action.equals("REMOVE");
        String op = remove ? "CANCEL" : action.equals("REPLACE") ? "REPLACE" : "REGISTER";
        if (!remove) {
            if (!first && step.previous().isEmpty())
                jdbc.sql("INSERT INTO reservation_scope(reservation_id) VALUES (?)")
                        .param(p.reservation())
                        .update();
            jdbc.sql(
                            "INSERT INTO document_version(version_id,document_type,change_kind,body,summary,registered_by,reservation_id,previous_version_id,effective_at,recorded_status,change_no) VALUES (?,'TERMS',?,?,?,?,nullif(?,''),nullif(?,''),?,?,?)")
                    .params(
                            p.version(),
                            p.kind(),
                            p.body(),
                            p.summary(),
                            actor,
                            p.reservation(),
                            step.previous(),
                            Timestamp.from(p.at()),
                            first ? "ACTIVE" : "PLANNED",
                            no)
                    .update();
        }
        jdbc.sql("INSERT INTO policy_change(change_id,version_id,change_no,action,actor_id) VALUES (?,?,?,?,?)")
                .params(change, p.version(), no, op, actor)
                .update();
        var audit = new Audit(
                "CHANGE",
                actor,
                "CENTRAL_MASTER",
                null,
                "API-POL-09",
                Objects.requireNonNullElse(LogContext.requestId(), change),
                "TERMS",
                null,
                change,
                op,
                no,
                p.version(),
                first ? null : p.reservation(),
                null);
        outbox.add(OutboxEvent.of(new EventType<>("EV-POL-02", 1, Audit.class), "audit-recorded", actor, audit)
                .withOccurredAt(now));
        if (first) return;
        jdbc.sql(
                        "INSERT INTO notice_dispatch(change_id,reservation_id,version_id,change_no,action,first_requested_at,next_attempt_at) VALUES (?,?,?,?,?,?,?)")
                .params(
                        change,
                        p.reservation(),
                        p.version(),
                        no,
                        action,
                        Timestamp.from(now),
                        Timestamp.from(now.plusSeconds(60)))
                .update();
        var notice = new Notice(
                "TERMS",
                null,
                null,
                p.reservation(),
                p.version(),
                no,
                action,
                op.equals("REPLACE") ? step.previous() : null,
                remove ? null : p.at(),
                remove ? null : p.kind(),
                remove ? null : p.summary(),
                remove ? null : "/policy/documents/" + p.version(),
                remove ? "CANCELLED" : null);
        outbox.add(OutboxEvent.of(new EventType<>("EV-POL-04", 1, Notice.class), "notice-requested", "TERMS", notice)
                .withOccurredAt(now));
    }
}
