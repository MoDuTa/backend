package com.moduta.integration.application;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

class PaymentTimeTest {
    @Test
    @org.junit.jupiter.api.DisplayName("D-PAY-29 결제와 환불의 혼합 정밀도 비교")
    void mixedPrecision() {
        var paid = PaymentTime.parse("2026-01-01T16:00:00Z");
        assertThat(PaymentTime.parse("2026-01-02").precedes(paid)).isFalse();
        assertThat(PaymentTime.parse("2026-01-01").precedes(paid)).isTrue();
        assertThat(PaymentTime.parse("2026-01-01T15:59:59Z").precedes(paid)).isTrue();
        assertThat(PaymentTime.parse("2026-01-02").at().getHour()).isZero();
        assertThat(PaymentTime.parse("2026-01-02").at().getOffset().getTotalSeconds())
                .isEqualTo(32400);
    }

    @Test
    @org.junit.jupiter.api.DisplayName("D-PAY-28 결제와 환불 중 늦은 시각을 기준으로 만료 계산")
    void laterTime() {
        var paid = PaymentTime.parse("2024-02-29");
        var refund = PaymentTime.parse("2024-03-01T09:00:00+09:00");
        assertThat(PaymentTime.expires(paid.at(), refund.at())).isEqualTo("2029-03-01T00:00:00Z");
        assertThat(PaymentTime.expires(paid.at(), paid.at())).isEqualTo("2029-02-27T15:00:00Z");
    }
}
