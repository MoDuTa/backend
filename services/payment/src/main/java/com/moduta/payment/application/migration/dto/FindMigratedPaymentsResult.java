package com.moduta.payment.application.migration.dto;

import com.moduta.payment.domain.migration.MigratedPaymentOutcome;
import org.jspecify.annotations.Nullable;

/**
 * F-PAY-10 저장 결과 조회. 반영 요청 번호 하나의 결과
 *
 * @param saved 저장한 값. 저장한 것이 없으면 없다
 */
public record FindMigratedPaymentsResult(
        String reflectRequestId,
        MigratedPaymentOutcome outcome,
        @Nullable MigratedPaymentResult saved) {}
