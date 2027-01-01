package com.moduta.rental.regional.domain.bike;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * bike가 아직 반영하지 않은 지정이나 해제.
 *
 * @param isClear 해제를 요청한 것인지
 * @param setSeq 요청에 담은 지정 순번. 해제면 해제에 담은 순번
 * @param occurredAt 처음 요청에 담은 발생 시각
 * @param requestedAt 그 지정이나 해제를 요청한 시각
 * @param nextSendAt 읽었을 때의 다시 보낼 시각
 * @param isAlertDue 오래 반영되지 않았는데 아직 운영 경보를 요청하지 않았는지
 */
public record PendingRestriction(
        long restrictionId,
        String bikeNo,
        String reasonType,
        @Nullable String basisId,
        boolean isClear,
        long setSeq,
        OffsetDateTime occurredAt,
        OffsetDateTime requestedAt,
        OffsetDateTime nextSendAt,
        boolean isAlertDue) {}
