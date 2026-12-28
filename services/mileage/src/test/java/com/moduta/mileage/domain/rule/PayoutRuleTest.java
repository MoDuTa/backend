package com.moduta.mileage.domain.rule;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_INVALID_REQUEST;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_RULE_RANGE_INVALID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PayoutRuleTest {

    private static final Instant NOW = Instant.parse("2026-12-28T02:00:00Z");

    @Test
    @DisplayName("F-MIL-01 허용 범위와 대소 관계를 만족하면 새 지급 기준을 생성한다")
    void createsValidRuleIncludingEqualBoundaries() {
        PayoutRule rule = PayoutRule.create("rule-1", 1, 1, 1, 1, 1, "  최소 경계  ", "admin-1", NOW);

        assertThat(rule.getMinPayout()).isEqualTo(1);
        assertThat(rule.getMaxPayout()).isEqualTo(1);
        assertThat(rule.getChangeReason()).isEqualTo("최소 경계");
    }

    @Test
    @DisplayName("F-MIL-01 E1 최소 기준 1P 미만 또는 대소 관계 위반 시 MIL_RULE_RANGE_INVALID로 거절한다")
    void rejectsInvalidRangeOrOrdering() {
        assertThatThrownBy(() -> PayoutRule.create("r1", 0, 100, 300, 600, 6000, null, "admin-1", NOW))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(MIL_RULE_RANGE_INVALID);

        assertThatThrownBy(() -> PayoutRule.create("r2", 100, 99, 300, 600, 6000, null, "admin-1", NOW))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(MIL_RULE_RANGE_INVALID);

        assertThatThrownBy(() -> PayoutRule.create("r3", 10, 301, 300, 600, 6000, null, "admin-1", NOW))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(MIL_RULE_RANGE_INVALID);

        assertThatThrownBy(() -> PayoutRule.create("r4", 10, 300, 700, 600, 6000, null, "admin-1", NOW))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(MIL_RULE_RANGE_INVALID);

        assertThatThrownBy(() -> PayoutRule.create("r5", 10, 300, 300, 7000, 6000, null, "admin-1", NOW))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(MIL_RULE_RANGE_INVALID);
    }

    @Test
    @DisplayName("F-MIL-01 변경 사유가 300자를 넘으면 MIL_INVALID_REQUEST로 거절한다")
    void rejectsOverlongReason() {
        String tooLong = "가".repeat(301);
        assertThatThrownBy(() -> PayoutRule.create("r6", 10, 300, 300, 600, 6000, tooLong, "admin-1", NOW))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(MIL_INVALID_REQUEST);
    }
}
