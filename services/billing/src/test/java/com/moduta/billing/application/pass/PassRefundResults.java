package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;

import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Completed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Failed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Outcome;
import java.time.OffsetDateTime;

/** {@code BillingFixture.addPaidPass}로 만든 이용권의 환불에 payment가 줄 결과. 요청의 응답처럼 회원과 지자체가 없다. */
final class PassRefundResults {

    static final OffsetDateTime COMPLETED_AT = START.plusSeconds(3);

    private PassRefundResults() {}

    /** 금액의 10분의 1을 마일리지로 돌려준다. */
    static ApplyRefundResultCommand completed(String refundAttemptId, String passId, int amount) {
        return result(
                refundAttemptId,
                passId,
                new Completed("REF-" + passId, amount, amount - amount / 10, amount / 10, COMPLETED_AT));
    }

    /** 30,000원의 카드 취소가 거절됐다. */
    static ApplyRefundResultCommand failed(String refundAttemptId, String passId) {
        return result(refundAttemptId, passId, new Failed("REF-" + passId, 30_000, "CANCEL_DECLINED", "ANOMALY"));
    }

    /** 카드 취소가 거절된 것을 EV-PAY-03으로 받았다. 이 이벤트에는 금액이 없다. */
    static ApplyRefundResultCommand failedByEvent(String refundAttemptId, String passId) {
        return ApplyRefundResultCommand.fromEvent(
                refundAttemptId,
                "PAY-" + passId,
                "ITEM-" + passId,
                null,
                "001",
                new Failed("REF-" + passId, null, "CANCEL_DECLINED", "ANOMALY"));
    }

    /** payment가 환불을 만들지 않았다. */
    static ApplyRefundResultCommand rejected(String refundAttemptId, String passId) {
        return result(refundAttemptId, passId, Failed.rejected("PAY_REFUND_EXCEEDS_BALANCE"));
    }

    private static ApplyRefundResultCommand result(String refundAttemptId, String passId, Outcome outcome) {
        return ApplyRefundResultCommand.of(refundAttemptId, "PAY-" + passId, "ITEM-" + passId, null, null, outcome);
    }
}
