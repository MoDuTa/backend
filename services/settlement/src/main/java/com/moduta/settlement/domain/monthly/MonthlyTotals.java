package com.moduta.settlement.domain.monthly;

import com.moduta.settlement.domain.monthly.HoldDetail.Difference;
import java.util.ArrayList;
import java.util.List;

/**
 * 한 달의 수납과 환불의 건수와 합계. settlement와 payment를 이 여덟 값으로 비교한다(R-SET-03).
 *
 * @param collectAmount 수납 항목 금액(원)
 * @param collectCardAmount 카드 결제액(원)
 * @param collectMileageAmount 마일리지 사용액(P)
 * @param refundAmount 환불 금액(원)
 * @param refundCardAmount 카드 취소액(원)
 * @param refundMileageAmount 마일리지 복구액(P)
 */
public record MonthlyTotals(
        long collectCount,
        long collectAmount,
        long collectCardAmount,
        long collectMileageAmount,
        long refundCount,
        long refundAmount,
        long refundCardAmount,
        long refundMileageAmount) {

    public static final MonthlyTotals ZERO = new MonthlyTotals(0, 0, 0, 0, 0, 0, 0, 0);

    /** 순카드 결제액(원). 환불이 더 많으면 음수다(D-SET-03). */
    public long netCardAmount() {
        return collectCardAmount - refundCardAmount;
    }

    /** 순마일리지 사용액(P) */
    public long netMileageAmount() {
        return collectMileageAmount - refundMileageAmount;
    }

    /** 월 정산액(원). 1P는 1원으로 더한다(R-SET-01). */
    public long settlementAmount() {
        return netCardAmount() + netMileageAmount();
    }

    public MonthlyTotals plus(MonthlyTotals other) {
        return new MonthlyTotals(
                collectCount + other.collectCount,
                collectAmount + other.collectAmount,
                collectCardAmount + other.collectCardAmount,
                collectMileageAmount + other.collectMileageAmount,
                refundCount + other.refundCount,
                refundAmount + other.refundAmount,
                refundCardAmount + other.refundCardAmount,
                refundMileageAmount + other.refundMileageAmount);
    }

    /** payment와 값이 다른 합계. 이름은 조회 API의 필드 이름이다(API 명세서 2.2). */
    public List<Difference> differencesFrom(MonthlyTotals payment) {
        List<Difference> differences = new ArrayList<>();
        addIfDifferent(differences, "collectCount", collectCount, payment.collectCount);
        addIfDifferent(differences, "collectAmount", collectAmount, payment.collectAmount);
        addIfDifferent(differences, "collectCardAmount", collectCardAmount, payment.collectCardAmount);
        addIfDifferent(differences, "collectMileageAmount", collectMileageAmount, payment.collectMileageAmount);
        addIfDifferent(differences, "refundCount", refundCount, payment.refundCount);
        addIfDifferent(differences, "refundAmount", refundAmount, payment.refundAmount);
        addIfDifferent(differences, "refundCardAmount", refundCardAmount, payment.refundCardAmount);
        addIfDifferent(differences, "refundMileageAmount", refundMileageAmount, payment.refundMileageAmount);
        return differences;
    }

    private static void addIfDifferent(List<Difference> differences, String field, long own, long payment) {
        if (own != payment) {
            differences.add(new Difference(field, Long.toString(own), Long.toString(payment)));
        }
    }
}
