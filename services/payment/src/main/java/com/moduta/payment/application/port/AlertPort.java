package com.moduta.payment.application.port;

import java.time.OffsetDateTime;
import java.util.Map;

/** ROOT 운영 경보의 요청(EV-COM-01). 업무 변경과 같은 트랜잭션에서 부른다. */
public interface AlertPort {

    void requestOpsAlert(OpsAlert alert);

    /** 운영 경보의 종류(API 명세서 4.4) */
    enum OpsAlertType {
        PAY_PAYMENT_UNRESOLVED,
        PAY_REFUND_UNRESOLVED,
        PAY_ABNORMAL_CANCEL_UNRESOLVED,
        PAY_ABNORMAL_CANCELED,
        PAY_ABNORMAL_CANCEL_REJECTED
    }

    /**
     * 운영 경보 하나.
     *
     * @param businessId 환불 미결이면 환불 번호, 나머지는 결제 번호. 종류와 함께 같은 경보를 한 번만 보내는 기준이 된다
     * @param params 문구에 필요한 값. 회원 번호는 넣지 않는다
     */
    record OpsAlert(
            OpsAlertType type,
            String tenantId,
            String paymentId,
            String businessId,
            OffsetDateTime occurredAt,
            Map<String, ?> params) {}
}
