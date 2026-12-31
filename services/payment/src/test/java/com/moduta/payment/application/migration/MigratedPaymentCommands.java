package com.moduta.payment.application.migration;

import com.moduta.payment.application.migration.dto.SaveMigratedPaymentCommand;
import com.moduta.payment.domain.migration.TimePrecision;
import java.time.OffsetDateTime;

/** 기존 서비스 결제의 저장 요청. 회원 U1이 지자체 001에서 카드로 낸 40,000원이다. */
public final class MigratedPaymentCommands {

    private MigratedPaymentCommands() {}

    /**
     * 환불하지 않은 결제
     *
     * @param requestId 반영 요청 번호. 기존 결제 번호는 여기에 {@code L-}을 붙인 값이다
     */
    public static SaveMigratedPaymentCommand.SaveMigratedPaymentCommandBuilder migrated(
            String requestId, String closedAt) {
        return SaveMigratedPaymentCommand.builder()
                .reflectRequestId(requestId)
                .userId("U1")
                .tenantId("001")
                .legacyOrgId("ORG_0001")
                .sourceSystemId("SYS_0001")
                .legacyPaymentId("L-" + requestId)
                .sourcePassId("T00001572")
                .productName("정기권 365일(2시간)")
                .amount(40000)
                .closedAt(OffsetDateTime.parse(closedAt))
                .closedAtPrecision(TimePrecision.SECOND)
                .legacyMethod("신용카드")
                .methodType("CARD");
    }

    /** 날짜까지만 있는 때에 10,000원을 환불한 결제 */
    public static SaveMigratedPaymentCommand.SaveMigratedPaymentCommandBuilder refunded(
            String requestId, String closedAt, String refundedOn) {
        return migrated(requestId, closedAt)
                .refundCompletedAt(OffsetDateTime.parse(refundedOn + "T00:00:00+09:00"))
                .refundCompletedAtPrecision(TimePrecision.DATE)
                .refundAmount(10000);
    }
}
