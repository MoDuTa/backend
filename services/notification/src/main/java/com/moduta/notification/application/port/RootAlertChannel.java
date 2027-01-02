package com.moduta.notification.application.port;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** F-NTF-03 알림 저장 및 전송. 발신자가 정한 기한 안에 기본 운영 채널에만 전달한다. */
public interface RootAlertChannel {
    record Alert(
            String deliveryId,
            String source,
            String kind,
            String tenant,
            String causeId,
            String businessId,
            String priority,
            String params,
            OffsetDateTime validUntil) {}

    enum Outcome {
        ACCEPTED,
        TEMP_FAILED,
        PERM_FAILED,
        UNKNOWN
    }

    /** 미접수가 확실한 일시 실패에만 다음 시각을 줄 수 있다. */
    record Result(Outcome outcome, @Nullable OffsetDateTime retryAt) {}

    Result send(Alert alert);
}
