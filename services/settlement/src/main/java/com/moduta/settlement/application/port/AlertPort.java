package com.moduta.settlement.application.port;

import java.time.OffsetDateTime;
import java.util.Map;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** ROOT 운영 경보의 요청(EV-COM-01). 업무 변경과 같은 트랜잭션에서 부른다. */
public interface AlertPort {

    void requestOpsAlert(OpsAlert alert);

    /** 운영 경보의 종류(API 명세서 4.1). 구현한 기능이 쓰는 값부터 둔다. */
    @Getter
    @RequiredArgsConstructor
    enum OpsAlertType {
        /** 수납·환불 이상 건 격리 */
        SET_ANOMALY_ISOLATED("URGENT"),
        /** 7일 뒤에도 확정하지 못한 월 정산 */
        SET_UNCLOSED_OVERDUE("NORMAL");

        private final String priority;
    }

    /**
     * 운영 경보 하나.
     *
     * @param causeId 받는 쪽이 같은 경보를 한 번만 처리하는 기준
     * @param params 문구에 필요한 값. 회원 번호와 금액은 넣지 않는다
     */
    record OpsAlert(
            OpsAlertType type,
            String tenantId,
            String causeId,
            String businessId,
            OffsetDateTime occurredAt,
            Map<String, ?> params) {}
}
