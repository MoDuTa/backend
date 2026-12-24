package com.moduta.report.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.report.application.closure.ApplyBreakdownCleared;
import com.moduta.report.application.closure.ApplyIntakeCompleted;
import com.moduta.report.application.closure.ApplyLongUnrecoveredChanged;
import com.moduta.report.application.closure.dto.ApplyBreakdownClearedCommand;
import com.moduta.report.application.closure.dto.ApplyIntakeCompletedCommand;
import com.moduta.report.application.closure.dto.ApplyLongUnrecoveredChangedCommand;
import com.moduta.report.infra.event.consume.dto.BreakdownReportClearedPayload;
import com.moduta.report.infra.event.consume.dto.CenterIntakeCompletedPayload;
import com.moduta.report.infra.event.consume.dto.LongUnrecoveredChangedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** F-RPT-07 회수 종결 결과 반영 Kafka 컨슈머(EV-FOP-02·EV-RNT-04·EV-BIK-03). */
@Component
@RequiredArgsConstructor
public class ClosureEventHandler {

    private static final EventType<CenterIntakeCompletedPayload> EV_FOP_02 =
            new EventType<>("EV-FOP-02", 1, CenterIntakeCompletedPayload.class);
    private static final EventType<LongUnrecoveredChangedPayload> EV_RNT_04 =
            new EventType<>("EV-RNT-04", 1, LongUnrecoveredChangedPayload.class);
    private static final EventType<BreakdownReportClearedPayload> EV_BIK_03 =
            new EventType<>("EV-BIK-03", 1, BreakdownReportClearedPayload.class);

    private final EventProcessor events;
    private final ApplyIntakeCompleted applyIntakeCompleted;
    private final ApplyLongUnrecoveredChanged applyLongUnrecoveredChanged;
    private final ApplyBreakdownCleared applyBreakdownCleared;

    @KafkaListener(topics = "#{@regionTopics.of('field-ops','center-intake-completed')}")
    public void onCenterIntakeCompleted(EventEnvelope event) {
        events.process(event, EV_FOP_02, payload -> {
            if (payload.intakeId() == null
                    || payload.bikeNo() == null
                    || payload.centerId() == null
                    || payload.completedAt() == null) {
                throw new UnreadableEventException("EV-FOP-02 필수 필드가 누락되었습니다");
            }
            applyIntakeCompleted.execute(ApplyIntakeCompletedCommand.builder()
                    .sourceEventId(event.eventId())
                    .intakeId(payload.intakeId())
                    .bikeNo(payload.bikeNo())
                    .centerId(payload.centerId())
                    .completedAt(payload.completedAt().toInstant())
                    .build());
        });
    }

    @KafkaListener(topics = "#{@regionTopics.of('rental','long-unrecovered-changed')}")
    public void onLongUnrecoveredChanged(EventEnvelope event) {
        events.process(event, EV_RNT_04, payload -> {
            if (payload.bikeNo() == null
                    || payload.longUnrecovered() == null
                    || payload.longChangeSeq() == null
                    || payload.changedAt() == null) {
                throw new UnreadableEventException("EV-RNT-04 필수 필드가 누락되었습니다");
            }
            applyLongUnrecoveredChanged.execute(ApplyLongUnrecoveredChangedCommand.builder()
                    .sourceEventId(event.eventId())
                    .bikeNo(payload.bikeNo())
                    .longUnrecovered(payload.longUnrecovered())
                    .longChangeSeq(payload.longChangeSeq())
                    .changedAt(payload.changedAt().toInstant())
                    .build());
        });
    }

    @KafkaListener(topics = "#{@regionTopics.of('bike','breakdown-report-cleared')}")
    public void onBreakdownReportCleared(EventEnvelope event) {
        events.process(event, EV_BIK_03, payload -> {
            if (payload.bikeNo() == null || payload.submittedAt() == null) {
                throw new UnreadableEventException("EV-BIK-03 필수 필드가 누락되었습니다");
            }
            applyBreakdownCleared.execute(ApplyBreakdownClearedCommand.builder()
                    .sourceEventId(event.eventId())
                    .bikeNo(payload.bikeNo())
                    .submittedAt(payload.submittedAt().toInstant())
                    .build());
        });
    }
}
