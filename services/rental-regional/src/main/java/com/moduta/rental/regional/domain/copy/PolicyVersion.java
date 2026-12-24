package com.moduta.rental.regional.domain.copy;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 지자체 운영 정책 버전 하나에서 대여가 쓰는 값(EV-POL-01, API-POL-19).
 *
 * @param changeSeq 이 버전을 전달한 변경 순서
 * @param chargeUnitMinutes 과금 단위(분). 요금 항목 세 개는 함께 비어 있을 수 있다
 * @param feeCap 요금 상한(원). null이면 상한이 없다
 */
public record PolicyVersion(
        String policyVersion,
        long changeSeq,
        OffsetDateTime effectiveAt,
        @Nullable Integer chargeUnitMinutes,
        @Nullable Integer unitFee,
        @Nullable Integer graceMinutes,
        @Nullable Integer feeCap,
        @Nullable Integer theftHours,
        @Nullable Integer lossHours) {

    private static final int MAX_ID_LENGTH = 40;

    /**
     * 받은 값으로 만든다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static PolicyVersion of(
            @Nullable String versionId,
            @Nullable Long changeNo,
            @Nullable OffsetDateTime effectiveAt,
            @Nullable Integer chargeUnitMinutes,
            @Nullable Integer unitFee,
            @Nullable Integer graceMinutes,
            @Nullable Integer feeCap,
            @Nullable Integer theftHours,
            @Nullable Integer lossHours) {
        String checkedId = requireVersionId(versionId);
        if (changeNo == null || changeNo < 1 || effectiveAt == null) {
            throw new IllegalArgumentException("정책 버전의 변경 순서나 시행 시각이 없습니다: " + versionId);
        }
        boolean isChargeEmpty = chargeUnitMinutes == null && unitFee == null && graceMinutes == null;
        boolean isChargeFilled = isAtLeast(chargeUnitMinutes, 1) && isAtLeast(unitFee, 0) && isAtLeast(graceMinutes, 0);
        if (!(isChargeEmpty || isChargeFilled)
                || !(feeCap == null || isAtLeast(feeCap, 0))
                || !(theftHours == null || isAtLeast(theftHours, 1))
                || !(lossHours == null || isAtLeast(lossHours, 1))) {
            throw new IllegalArgumentException("정책 버전의 값이 계약과 다릅니다: " + versionId);
        }
        return new PolicyVersion(
                checkedId,
                changeNo,
                effectiveAt,
                chargeUnitMinutes,
                unitFee,
                graceMinutes,
                feeCap,
                theftHours,
                lossHours);
    }

    static String requireVersionId(@Nullable String versionId) {
        if (versionId == null || versionId.isBlank() || versionId.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException("정책 버전 번호가 맞지 않습니다: " + versionId);
        }
        return versionId;
    }

    private static boolean isAtLeast(@Nullable Integer value, int minimum) {
        return value != null && value >= minimum;
    }
}
