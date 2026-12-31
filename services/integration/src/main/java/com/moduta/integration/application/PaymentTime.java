package com.moduta.integration.application;

import java.time.*;

/** D-PAY-28·29 원본 날짜 정밀도는 결제와 환불에 각각 적용한다. */
record PaymentTime(OffsetDateTime at, String precision) {
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    static PaymentTime parse(String raw) {
        if (raw.length() == 10)
            return new PaymentTime(LocalDate.parse(raw).atStartOfDay(KOREA).toOffsetDateTime(), "DATE");
        var value = OffsetDateTime.parse(raw);
        if (value.getNano() != 0) throw new IllegalArgumentException("초 미만 결제 시각");
        return new PaymentTime(value, "SECOND");
    }

    boolean precedes(PaymentTime paid) {
        if (precision.equals("SECOND") && paid.precision.equals("SECOND")) return at.isBefore(paid.at);
        return at.atZoneSameInstant(KOREA)
                .toLocalDate()
                .isBefore(paid.at.atZoneSameInstant(KOREA).toLocalDate());
    }

    static Instant expires(OffsetDateTime paid, OffsetDateTime refund) {
        return (paid.isAfter(refund) ? paid : refund)
                .atZoneSameInstant(KOREA)
                .plusYears(5)
                .toInstant();
    }
}
