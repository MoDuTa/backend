package com.moduta.billing.domain.copy;

import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 지자체 운영 정책 버전 하나에서 청구가 쓰는 값(EV-POL-01, API-POL-19).
 *
 * @param changeSeq 이 버전을 마지막으로 전달한 변경 순서
 * @param refundWindowDays 미사용 환불 신청 기한(일). 첫 기본 정책은 환불 기준 두 개가 함께 비어 온다
 * @param partialRefund 사용 후 부분환불 방식
 */
public record PolicyVersion(
        String policyVersion,
        long changeSeq,
        OffsetDateTime effectiveAt,
        @Nullable Integer refundWindowDays,
        @Nullable PartialRefund partialRefund,
        List<PassProduct> products) {

    private static final int MAX_ID_LENGTH = 40;

    /** 사용 후 부분환불 방식 */
    public enum PartialRefund {
        NONE,
        PRORATED
    }

    /**
     * policy가 준 값으로 만든다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static PolicyVersion of(
            @Nullable String versionId,
            @Nullable Long changeNo,
            @Nullable OffsetDateTime effectiveAt,
            @Nullable Integer refundDays,
            @Nullable String refundType,
            @Nullable List<PassProduct> products) {
        String checkedId = requireVersionId(versionId);
        if (effectiveAt == null || products == null) {
            throw new IllegalArgumentException("정책 버전의 시행 시각이나 상품 목록이 없습니다: " + versionId);
        }
        if ((refundDays == null) != (refundType == null) || (refundDays != null && refundDays < 0)) {
            throw new IllegalArgumentException("정책 버전의 환불 기준이 계약과 다릅니다: " + versionId);
        }
        if (products.stream().map(PassProduct::productId).distinct().count() != products.size()) {
            throw new IllegalArgumentException("정책 버전에 같은 상품이 두 번 있습니다: " + versionId);
        }
        return new PolicyVersion(
                checkedId,
                requireChangeNo(changeNo),
                effectiveAt,
                refundDays,
                refundType == null ? null : PartialRefund.valueOf(refundType),
                List.copyOf(products));
    }

    static String requireVersionId(@Nullable String versionId) {
        if (versionId == null || versionId.isBlank() || versionId.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException("정책 버전 번호가 맞지 않습니다: " + versionId);
        }
        return versionId;
    }

    static long requireChangeNo(@Nullable Long changeNo) {
        if (changeNo == null || changeNo < 1) {
            throw new IllegalArgumentException("정책의 변경 순서가 맞지 않습니다: " + changeNo);
        }
        return changeNo;
    }
}
