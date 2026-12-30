package com.moduta.payment.domain.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MigratedPaymentTest {

    @ParameterizedTest
    @CsvSource({
        // 5년이 되는 때부터 지난 것이다
        "2021-12-19T10:00:00+09:00, , 2026-12-19T09:59:59.999999+09:00, false",
        "2021-12-19T10:00:00+09:00, , 2026-12-19T10:00:00+09:00, true",
        // 환불이 늦으면 환불 시각부터 센다
        "2021-12-19T10:00:00+09:00, 2022-01-05T00:00:00+09:00, 2027-01-04T23:59:59+09:00, false",
        "2021-12-19T10:00:00+09:00, 2022-01-05T00:00:00+09:00, 2027-01-05T00:00:00+09:00, true",
        // 같은 날 환불했는데 환불은 날짜까지만 있으면 결제 시각이 더 늦다
        "2021-12-19T10:00:00+09:00, 2021-12-19T00:00:00+09:00, 2026-12-19T09:59:59+09:00, false",
        // 한국 날짜로 2월 29일이라 5년 뒤는 2월 28일이다. UTC로 더하면 하루 어긋난다
        "2024-02-28T15:30:00Z, , 2029-02-28T00:29:59+09:00, false",
        "2024-02-28T15:30:00Z, , 2029-02-28T00:30:00+09:00, true"
    })
    @DisplayName("D-PAY-28 보관 기간은 결제 시각과 환불 시각 중 늦은 때부터 한국 시간으로 5년이다")
    void isRetentionOver(
            OffsetDateTime closedAt, @Nullable OffsetDateTime refundedAt, OffsetDateTime now, boolean over) {
        MigratedPayment payment = MigratedPayment.builder()
                .closedAt(closedAt)
                .refundCompletedAt(refundedAt)
                .build();

        assertThat(payment.isRetentionOverAt(now)).isEqualTo(over);
    }
}
