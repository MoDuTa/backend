package com.moduta.payment.infra.client.mileage;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.payment.application.port.MileageHoldResult;
import com.moduta.payment.application.port.MileagePort;
import com.moduta.payment.infra.client.mileage.dto.HoldMileageClientRequest;
import com.moduta.payment.infra.client.mileage.dto.HoldMileageClientResponse;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/** 결제 마일리지 보류(API-MIL-11). 응답을 옮기는 방법은 API 명세서 3.9를 따른다. */
@Component
@RequiredArgsConstructor
class MileageClientAdapter implements MileagePort {

    private static final Logger log = LoggerFactory.getLogger(MileageClientAdapter.class);
    private static final int SERVER_ERROR = 500;

    private final MileageClient client;

    @Override
    public MileageHoldResult hold(String paymentId, long requestSeq, String userId, String tenantId, int amount) {
        HoldMileageClientRequest request = HoldMileageClientRequest.builder()
                .paymentId(paymentId)
                .requestSeq(requestSeq)
                .userId(userId)
                .tenantId(tenantId)
                .amount(amount)
                .build();
        @Nullable ApiResponse<@Nullable HoldMileageClientResponse> response;
        try {
            response = client.hold(paymentId + ":" + requestSeq, request);
        } catch (RemoteCallException e) {
            return toResult(e, requestSeq);
        } catch (RestClientException e) {
            log.error("마일리지 보류의 응답을 읽지 못했습니다. 요청 차수 {}", requestSeq, e);
            return MileageHoldResult.UNAVAILABLE;
        }
        @Nullable HoldMileageClientResponse data = response == null ? null : response.data();
        if (data == null || !"HELD".equals(data.getStatus())) {
            log.error("마일리지 보류의 응답이 계약과 다릅니다. 요청 차수 {}, 상태 {}", requestSeq, data == null ? null : data.getStatus());
            return MileageHoldResult.UNAVAILABLE;
        }
        return MileageHoldResult.HELD;
    }

    private static MileageHoldResult toResult(RemoteCallException e, long requestSeq) {
        // 탈퇴한 이용자는 쓸 마일리지가 없으므로 잔액 부족과 같다
        if (e.hasCode("MIL_BALANCE_INSUFFICIENT") || e.hasCode("MIL_USER_WITHDRAWN")) {
            return MileageHoldResult.INSUFFICIENT;
        }
        if (e.hasCode("MIL_PAYMENT_CLOSED") || e.hasCode("MIL_HOLD_SEQ_STALE")) {
            return MileageHoldResult.OUTDATED;
        }
        @Nullable Integer status = e.getStatus();
        if (status == null || status >= SERVER_ERROR) {
            log.warn("마일리지를 보류하지 못해 결제 대기로 둡니다. 요청 차수 {}: {}", requestSeq, e.getMessage());
        } else {
            log.error("마일리지 보류가 정상이면 생기지 않는 오류로 거절됐습니다. 요청 차수 {}: {}", requestSeq, e.getMessage());
        }
        return MileageHoldResult.UNAVAILABLE;
    }
}
