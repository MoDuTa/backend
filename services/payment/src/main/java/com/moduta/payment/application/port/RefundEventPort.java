package com.moduta.payment.application.port;

import com.moduta.payment.application.refund.dto.RefundResult;
import com.moduta.payment.domain.payment.ItemType;
import java.time.OffsetDateTime;

/** 환불 이벤트. 상태를 바꾼 트랜잭션에서 아웃박스에 넣고, 환불 하나에 둘 중 하나만 한 번 보낸다. */
public interface RefundEventPort {

    /** EV-PAY-02 환불 완료 */
    void publishCompleted(RefundResult refund, ItemType itemType);

    /** EV-PAY-03 환불 실패 */
    void publishFailed(RefundResult refund, OffsetDateTime failedAt);
}
