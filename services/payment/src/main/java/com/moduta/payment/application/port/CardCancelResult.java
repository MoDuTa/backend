package com.moduta.payment.application.port;

import com.moduta.payment.domain.refund.DeclineReason;
import org.jspecify.annotations.Nullable;

/**
 * 카드 취소의 요청이나 조회의 결과(API 명세서 3.9).
 *
 * @param declineReason 거절일 때만 있고, 받지 못했거나 모르는 값이면 null(D-PAY-21)
 */
public record CardCancelResult(Outcome outcome, @Nullable DeclineReason declineReason) {

    public static final CardCancelResult CANCELED = new CardCancelResult(Outcome.CANCELED, null);
    public static final CardCancelResult NOT_FOUND = new CardCancelResult(Outcome.NOT_FOUND, null);
    public static final CardCancelResult UNKNOWN = new CardCancelResult(Outcome.UNKNOWN, null);

    public static CardCancelResult declined(@Nullable DeclineReason reason) {
        return new CardCancelResult(Outcome.DECLINED, reason);
    }

    public enum Outcome {
        CANCELED,
        DECLINED,
        /** 취소 기록이 없다고 분명히 답했다. 조회에만 있다. */
        NOT_FOUND,
        /** 답이 없거나 알 수 없는 답이다. 취소됐을 수 있으므로 실패로 보지 않는다(R-PAY-03). */
        UNKNOWN
    }
}
