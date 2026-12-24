package com.moduta.report.domain.report;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_FORBIDDEN;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** F-RPT-02~04 시민 공개 답변을 새로 쓰거나 고친 한 번(report_reply 테이블). */
@Getter
@Entity
@Table(name = "report_reply")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReportReply {

    @EmbeddedId
    private ReportReplyId id;

    @Column(name = "reply_text", length = 500, nullable = false)
    private String replyText;

    @Enumerated(EnumType.STRING)
    @Column(name = "change_kind", length = 8, nullable = false)
    private ReplyChangeKind changeKind;

    @Column(name = "decision_id", length = 40)
    private @Nullable String decisionId;

    @Column(name = "actor_id", length = 40, nullable = false)
    private String actorId;

    @Enumerated(EnumType.STRING)
    @Column(name = "actor_role", length = 16, nullable = false)
    private UserRole actorRole;

    @Column(name = "request_id", length = 80, nullable = false)
    private String requestId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status_at_reply", length = 16, nullable = false)
    private ReportStatus statusAtReply;

    @Column(name = "replied_at", nullable = false)
    private Instant repliedAt;

    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Column(name = "created_at", insertable = false, updatable = false)
    private @Nullable Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private @Nullable Instant updatedAt;

    private ReportReply(
            ReportReplyId id,
            String replyText,
            ReplyChangeKind changeKind,
            @Nullable String decisionId,
            String actorId,
            UserRole actorRole,
            String requestId,
            ReportStatus statusAtReply,
            Instant repliedAt,
            UUID eventId) {
        this.id = Objects.requireNonNull(id);
        this.replyText = replyText;
        this.changeKind = changeKind;
        this.decisionId = decisionId;
        this.actorId = Objects.requireNonNull(actorId);
        this.actorRole = actorRole;
        this.requestId = Objects.requireNonNull(requestId);
        this.statusAtReply = Objects.requireNonNull(statusAtReply);
        this.repliedAt = Objects.requireNonNull(repliedAt);
        this.eventId = Objects.requireNonNull(eventId);
    }

    public static ReportReply create(
            String reportId,
            int replySeq,
            String replyText,
            @Nullable String decisionId,
            String actorId,
            UserRole actorRole,
            String requestId,
            ReportStatus statusAtReply,
            Instant repliedAt,
            UUID eventId) {
        if (replySeq < 1 || replyText == null || replyText.isBlank()) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        if (actorRole != UserRole.TENANT_MASTER
                && actorRole != UserRole.TENANT_GENERAL
                && actorRole != UserRole.CENTRAL_MASTER) {
            throw new BusinessException(RPT_FORBIDDEN);
        }
        ReplyChangeKind kind = replySeq == 1 ? ReplyChangeKind.NEW : ReplyChangeKind.EDIT;
        return new ReportReply(
                new ReportReplyId(reportId, replySeq),
                replyText.strip(),
                kind,
                decisionId,
                actorId,
                actorRole,
                requestId,
                statusAtReply,
                repliedAt,
                eventId);
    }
}
