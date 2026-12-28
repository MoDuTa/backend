package com.moduta.prediction.domain.relocation;

import com.moduta.prediction.domain.copy.LocalIds;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 대여소 방문 한 번의 재배치 완료(EV-FOP-01).
 *
 * @param deployedQty 정상 배치 확정 대수
 * @param collectedQty 정상 수거 확정 대수
 */
public record RelocationDone(
        String visitId, String stationId, OffsetDateTime completedAt, int deployedQty, int collectedQty) {

    /**
     * 받은 값으로 만든다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static RelocationDone of(
            String tenantId,
            @Nullable String visitId,
            @Nullable String stationId,
            @Nullable OffsetDateTime completedAt,
            @Nullable Integer deployedQty,
            @Nullable Integer collectedQty) {
        String checkedId = LocalIds.require(visitId);
        String checkedStationId = LocalIds.requireStation(tenantId, stationId);
        if (completedAt == null
                || deployedQty == null
                || deployedQty < 0
                || collectedQty == null
                || collectedQty < 0
                || (deployedQty == 0 && collectedQty == 0)) {
            throw new IllegalArgumentException("재배치 완료의 값이 계약과 다릅니다: " + visitId);
        }
        return new RelocationDone(checkedId, checkedStationId, completedAt, deployedQty, collectedQty);
    }
}
