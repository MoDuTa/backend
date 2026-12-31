package com.moduta.settlement.application.collection.dto;

import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.RecordSource;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SET-04 수납 반영. 성공한 결제 하나. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReflectCollectionCommand {
    private final String paymentId;
    private final String tenantId;

    /** payment가 성공을 확정한 시각. 정산월을 정한다 */
    private final OffsetDateTime closedAt;

    private final List<Item> items;
    private final RecordSource source;

    /**
     * 결제 항목 하나. 금액은 받은 그대로다.
     *
     * @param amount 항목 금액(원)
     * @param cardAmount 카드 결제액(원)
     * @param mileageAmount 마일리지 사용액(P)
     */
    public record Item(
            String paymentItemId,
            ItemType itemType,
            @Nullable Integer amount,
            @Nullable Integer cardAmount,
            @Nullable Integer mileageAmount) {}
}
