package com.moduta.billing.domain.copy;

import org.jspecify.annotations.Nullable;

/**
 * 정책 버전 하나에 든 이용권 상품(ERD 3.23).
 *
 * @param productId policy의 상품 코드
 * @param validDays 유효기간(일)
 */
public record PassProduct(
        String productId, String productName, int price, int rideMinutes, int validDays, boolean isOnSale) {

    private static final int MAX_ID_LENGTH = 40;
    private static final int MAX_NAME_LENGTH = 100;

    /** policy가 답하는 판매 상태 */
    private enum SaleStatus {
        SELLING,
        STOPPED
    }

    /**
     * policy가 준 값으로 만든다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static PassProduct of(
            @Nullable String productCode,
            @Nullable String productName,
            @Nullable Integer price,
            @Nullable Integer rideMinutes,
            @Nullable Integer validityDays,
            @Nullable String saleStatus) {
        if (productCode == null
                || productCode.isBlank()
                || productCode.length() > MAX_ID_LENGTH
                || productName == null
                || productName.isBlank()
                || productName.length() > MAX_NAME_LENGTH
                || price == null
                || price < 0
                || rideMinutes == null
                || rideMinutes < 1
                || validityDays == null
                || validityDays < 1
                || saleStatus == null) {
            throw new IllegalArgumentException("이용권 상품의 값이 계약과 다릅니다: " + productCode);
        }
        return new PassProduct(
                productCode,
                productName,
                price,
                rideMinutes,
                validityDays,
                SaleStatus.valueOf(saleStatus) == SaleStatus.SELLING);
    }
}
