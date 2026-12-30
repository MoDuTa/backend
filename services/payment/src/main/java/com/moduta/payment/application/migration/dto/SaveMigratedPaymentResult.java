package com.moduta.payment.application.migration.dto;

import com.moduta.payment.domain.migration.MigratedPaymentOutcome;
import com.moduta.payment.domain.migration.MigratedPaymentRejectReason;
import org.jspecify.annotations.Nullable;

/**
 * F-PAY-10 기존 서비스 결제 저장의 결과
 *
 * @param rejectReason 최종 거절일 때만 있다
 * @param firstReflectRequestId 처음 저장한 건의 반영 요청 번호. 다른 번호로 온 같은 원본일 때만 있다
 * @param saved 저장한 값. 최종 거절이면 없다
 */
public record SaveMigratedPaymentResult(
        String reflectRequestId,
        MigratedPaymentOutcome outcome,
        @Nullable MigratedPaymentRejectReason rejectReason,
        @Nullable String firstReflectRequestId,
        @Nullable MigratedPaymentResult saved) {}
