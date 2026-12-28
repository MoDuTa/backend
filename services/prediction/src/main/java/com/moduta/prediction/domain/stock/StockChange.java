package com.moduta.prediction.domain.stock;

import com.moduta.prediction.domain.copy.LocalIds;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 대여소별 재고 변경 한 건(EV-RNT-05).
 *
 * @param stockCount 대여 가능 자전거 수
 * @param stockSeq 차수. rental이 대여소마다 1부터 올린다
 * @param changedAt 수량이 바뀐 시각. 다시 보낸 것도 그 차수가 처음 바뀐 시각이다
 * @param isResend 다시 보내기 표시. 참이면 이미 남긴 차수라도 받은 수량으로 맞춘다(Rent D-RNT-155)
 */
public record StockChange(String stationId, int stockCount, long stockSeq, OffsetDateTime changedAt, boolean isResend) {

    /**
     * 받은 값으로 만든다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static StockChange of(
            String tenantId,
            @Nullable String stationId,
            @Nullable Integer stockCount,
            @Nullable Long stockSeq,
            @Nullable OffsetDateTime changedAt,
            @Nullable Boolean isResend) {
        String checkedId = LocalIds.requireStation(tenantId, stationId);
        if (stockCount == null
                || stockCount < 0
                || stockSeq == null
                || stockSeq < 1
                || changedAt == null
                || isResend == null) {
            throw new IllegalArgumentException("재고 변경의 값이 계약과 다릅니다: %s 차수 %d".formatted(stationId, stockSeq));
        }
        return new StockChange(checkedId, stockCount, stockSeq, changedAt, isResend);
    }
}
