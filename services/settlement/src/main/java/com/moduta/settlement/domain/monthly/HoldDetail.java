package com.moduta.settlement.domain.monthly;

import com.moduta.settlement.domain.anomaly.AnomalyTarget;
import com.moduta.settlement.domain.collection.CollectionItem;
import com.moduta.settlement.domain.refund.Refund;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 보류한 달의 어디가 payment와 다른지(D-SET-20). 이 모양 그대로 저장하고 중앙 조회에 준다. 회원 번호는 넣지 않는다.
 *
 * @param differences 값이 다른 합계
 * @param items 값이 다르거나 payment에 없는 항목
 * @param isTruncated 항목이 많아 일부만 담았는지
 */
public record HoldDetail(List<Difference> differences, List<Item> items, boolean isTruncated) {

    /** 담는 항목 수(기능명세서 0.5의 안) */
    public static final int MAX_ITEMS = 100;

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    /** 항목이 상한을 넘으면 앞에서부터 담고 잘렸다고 표시한다. */
    public static HoldDetail of(List<Difference> differences, List<Item> items) {
        boolean isTruncated = items.size() > MAX_ITEMS;
        return new HoldDetail(
                List.copyOf(differences), List.copyOf(isTruncated ? items.subList(0, MAX_ITEMS) : items), isTruncated);
    }

    public record Difference(String field, String settlementValue, String paymentValue) {}

    /**
     * 확인할 항목 하나
     *
     * @param targetId 수납이면 항목 번호, 환불이면 환불 번호
     * @param paymentItemId 원 결제 항목의 번호
     * @param amount settlement가 가진 금액(원)
     * @param occurredAt 결제 종료 시각이나 환불 완료 시각
     */
    public record Item(
            AnomalyTarget targetType,
            String targetId,
            String paymentItemId,
            int amount,
            OffsetDateTime occurredAt,
            Kind kind) {

        public static Item of(CollectionItem item, Kind kind) {
            return new Item(
                    AnomalyTarget.COLLECTION,
                    item.paymentItemId(),
                    item.paymentItemId(),
                    item.amount().total(),
                    toKoreanTime(item.closedAt()),
                    kind);
        }

        public static Item of(Refund refund, Kind kind) {
            return new Item(
                    AnomalyTarget.REFUND,
                    refund.refundId(),
                    refund.paymentItemId(),
                    refund.amount().total(),
                    toKoreanTime(refund.completedAt()),
                    kind);
        }

        private static OffsetDateTime toKoreanTime(OffsetDateTime time) {
            return time.atZoneSameInstant(KOREA).toOffsetDateTime();
        }
    }

    public enum Kind {
        /** payment와 번호는 같은데 값이 다름 */
        VALUE_DIFFERENT,
        /** payment 항목 목록에 없음 */
        NOT_IN_PAYMENT
    }
}
