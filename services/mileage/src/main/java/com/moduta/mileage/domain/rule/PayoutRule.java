package com.moduta.mileage.domain.rule;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_INVALID_REQUEST;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_RULE_RANGE_INVALID;

import com.moduta.common.core.error.BusinessException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** F-MIL-01 마일리지 지급 기준의 한 판(payout_rule 테이블). 수정하지 않고 새 행으로 쌓는다. */
@Getter
@Entity
@Table(name = "payout_rule")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PayoutRule {

    public static final int MAX_REASON_LENGTH = 300;

    @Id
    @Column(name = "rule_id", length = 40, nullable = false)
    private String ruleId;

    @Column(name = "rule_seq", insertable = false, updatable = false, nullable = false)
    private long ruleSeq;

    @Column(name = "min_payout", nullable = false)
    private int minPayout;

    @Column(name = "max_payout", nullable = false)
    private int maxPayout;

    @Column(name = "ride_limit", nullable = false)
    private int rideLimit;

    @Column(name = "daily_limit", nullable = false)
    private int dailyLimit;

    @Column(name = "monthly_limit", nullable = false)
    private int monthlyLimit;

    @Column(name = "change_reason", length = 300)
    private @Nullable String changeReason;

    @Column(name = "changed_by", length = 40, nullable = false)
    private String changedBy;

    @Column(name = "effective_at", nullable = false)
    private Instant effectiveAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private @Nullable Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private @Nullable Instant updatedAt;

    private PayoutRule(
            String ruleId,
            int minPayout,
            int maxPayout,
            int rideLimit,
            int dailyLimit,
            int monthlyLimit,
            @Nullable String changeReason,
            String changedBy,
            Instant effectiveAt) {
        this.ruleId = Objects.requireNonNull(ruleId);
        this.minPayout = minPayout;
        this.maxPayout = maxPayout;
        this.rideLimit = rideLimit;
        this.dailyLimit = dailyLimit;
        this.monthlyLimit = monthlyLimit;
        this.changeReason = changeReason;
        this.changedBy = Objects.requireNonNull(changedBy);
        this.effectiveAt = Objects.requireNonNull(effectiveAt).truncatedTo(ChronoUnit.MICROS);
    }

    /** F-MIL-01 새 지급 기준 생성. 안전 범위와 한도의 대소 관계를 검증한다(E1). */
    public static PayoutRule create(
            String ruleId,
            int minPayout,
            int maxPayout,
            int rideLimit,
            int dailyLimit,
            int monthlyLimit,
            @Nullable String changeReason,
            String changedBy,
            Instant effectiveAt) {
        if (minPayout < 1
                || maxPayout < minPayout
                || maxPayout > rideLimit
                || rideLimit > dailyLimit
                || dailyLimit > monthlyLimit) {
            throw new BusinessException(MIL_RULE_RANGE_INVALID);
        }
        String normalizedReason = normalizeReason(changeReason);
        return new PayoutRule(
                ruleId,
                minPayout,
                maxPayout,
                rideLimit,
                dailyLimit,
                monthlyLimit,
                normalizedReason,
                changedBy,
                effectiveAt);
    }

    private static @Nullable String normalizeReason(@Nullable String changeReason) {
        if (changeReason == null) {
            return null;
        }
        String trimmed = changeReason.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_REASON_LENGTH) {
            throw new BusinessException(MIL_INVALID_REQUEST, "변경 사유는 300자 이하여야 합니다.");
        }
        return trimmed;
    }
}
