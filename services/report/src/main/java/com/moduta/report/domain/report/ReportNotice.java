package com.moduta.report.domain.report;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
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

/** F-RPT-01·07·09 신고 하나에 한 번만 보내는 알림 요청 기록(report_notice 테이블). */
@Getter
@Entity
@Table(name = "report_notice")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReportNotice {

    @EmbeddedId
    private ReportNoticeId id;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Enumerated(EnumType.STRING)
    @Column(name = "realert_scope", length = 20)
    private @Nullable RealertScope realertScope;

    @Enumerated(EnumType.STRING)
    @Column(name = "close_reason", length = 20)
    private @Nullable CloseReason closeReason;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", length = 12)
    private @Nullable NoticeChannel channel;

    @Column(name = "created_at", insertable = false, updatable = false)
    private @Nullable Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private @Nullable Instant updatedAt;

    private ReportNotice(
            ReportNoticeId id,
            Instant requestedAt,
            UUID eventId,
            @Nullable RealertScope realertScope,
            @Nullable CloseReason closeReason,
            @Nullable NoticeChannel channel) {
        this.id = Objects.requireNonNull(id);
        this.requestedAt = Objects.requireNonNull(requestedAt);
        this.eventId = Objects.requireNonNull(eventId);
        this.realertScope = realertScope;
        this.closeReason = closeReason;
        this.channel = channel;
    }

    /** EV-RPT-01 신규 신고 알림 기록 생성. */
    public static ReportNotice forNewReport(String reportId, Instant requestedAt, UUID eventId) {
        return new ReportNotice(
                new ReportNoticeId(reportId, NoticeType.NEW_REPORT), requestedAt, eventId, null, null, null);
    }

    /** EV-RPT-03 도난 보류 신고 재알림 기록 생성. */
    public static ReportNotice forTheftHoldRealert(
            String reportId, Instant requestedAt, UUID eventId, RealertScope realertScope) {
        return new ReportNotice(
                new ReportNoticeId(reportId, NoticeType.THEFT_HOLD_REALERT),
                requestedAt,
                eventId,
                Objects.requireNonNull(realertScope),
                null,
                null);
    }

    /** EV-RPT-04 신고 종료 안내 기록 생성. */
    public static ReportNotice forCloseNotice(
            String reportId, Instant requestedAt, UUID eventId, CloseReason closeReason) {
        NoticeChannel channel = switch (closeReason) {
            case INTAKE_DONE, LONG_UNRECOVERED, BREAKDOWN_CLEARED -> NoticeChannel.INBOX;
            case UNREGISTERED_BIKE -> NoticeChannel.INBOX_PUSH;
            default -> throw new BusinessException(RPT_INVALID_INPUT);
        };
        return new ReportNotice(
                new ReportNoticeId(reportId, NoticeType.CLOSE_NOTICE),
                requestedAt,
                eventId,
                null,
                closeReason,
                channel);
    }
}
