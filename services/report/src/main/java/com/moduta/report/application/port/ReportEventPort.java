package com.moduta.report.application.port;

import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.NoticeChannel;
import com.moduta.report.domain.report.RealertScope;
import com.moduta.report.domain.report.ReplyChangeKind;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** F-RPT-01·03·07·09 report 아웃박스 알림 이벤트 발행 포트(EV-RPT-01~04). */
public interface ReportEventPort {

    /** EV-RPT-01 지자체 관리자(또는 운영 종료 후 중앙 MASTER) 신규 신고 알림 요청을 아웃박스에 기록한다. */
    UUID publishNewReportAlert(
            String reportId,
            ReportType reportType,
            @Nullable ReportSubType subType,
            boolean ridingAtReport,
            boolean lossInUse,
            boolean tenantEnded,
            Instant receivedAt);

    /** EV-RPT-02 신고 답변 알림 요청을 아웃박스에 기록한다(답변 본문은 담지 않는다). */
    UUID publishReplyAlert(
            String reportId,
            String reporterId,
            ReportType reportType,
            int replySeq,
            ReplyChangeKind changeKind,
            Instant repliedAt);

    /** EV-RPT-03 도난 보류 신고 재알림 요청을 아웃박스에 기록한다(신고자·신고 내용·자전거 번호 미포함). */
    UUID publishTheftHoldRealert(String reportId, RealertScope realertScope, Instant receivedAt, Instant requestedAt);

    /** EV-RPT-04 시민 신고 종료 안내 요청을 아웃박스에 기록한다. */
    UUID publishCloseNotice(
            String reportId,
            String reporterId,
            ReportType reportType,
            String bikeNo,
            CloseReason closeReason,
            NoticeChannel channel,
            Instant closedAt);
}
