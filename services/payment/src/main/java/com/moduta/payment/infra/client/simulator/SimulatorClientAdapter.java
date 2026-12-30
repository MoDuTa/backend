package com.moduta.payment.infra.client.simulator;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.payment.application.port.ApprovalLookupResult;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.CardCancelResult;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.payment.MockCard;
import com.moduta.payment.domain.refund.DeclineReason;
import com.moduta.payment.infra.client.simulator.dto.ApprovePaymentClientRequest;
import com.moduta.payment.infra.client.simulator.dto.ApprovePaymentClientResponse;
import com.moduta.payment.infra.client.simulator.dto.CancelPaymentClientRequest;
import com.moduta.payment.infra.client.simulator.dto.CardCancelClientResponse;
import com.moduta.payment.infra.client.simulator.dto.GetApprovalClientResponse;
import java.util.Arrays;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/**
 * 카드 승인과 취소, 그 조회(API-SIM-16~19). 결과를 분명히 답한 것만 결과로 보고, 나머지는 모두 결과를 모르는 것으로 둔다(API 명세서 3.9).
 *
 * <p>거래나 취소 기록이 없다는 답도 200의 {@code NOT_FOUND}만 믿는다. 404는 응답 없음과 같다.
 */
@Component
@RequiredArgsConstructor
class SimulatorClientAdapter implements SimulatorPort {

    private static final Logger log = LoggerFactory.getLogger(SimulatorClientAdapter.class);
    private static final int SERVER_ERROR = 500;

    private final SimulatorClient client;

    @Override
    public CardApprovalResult requestApproval(String paymentId, int cardAmount, MockCard mockCard) {
        ApprovePaymentClientRequest request = ApprovePaymentClientRequest.builder()
                .paymentId(paymentId)
                .amount(cardAmount)
                .mockCard(mockCard.name())
                .build();
        @Nullable ApprovePaymentClientResponse data = call("카드 승인", () -> client.approvePayment(request));
        if (data == null) {
            return CardApprovalResult.UNKNOWN;
        }
        return switch (data.getResult()) {
            case "APPROVED" -> CardApprovalResult.APPROVED;
            case "DECLINED" -> CardApprovalResult.DECLINED;
            case null, default -> {
                logUnknownResult("카드 승인", data.getResult());
                yield CardApprovalResult.UNKNOWN;
            }
        };
    }

    @Override
    public ApprovalLookupResult findApproval(String paymentId) {
        @Nullable GetApprovalClientResponse data = call("승인 확인", () -> client.getApproval(paymentId));
        if (data == null) {
            return ApprovalLookupResult.UNKNOWN;
        }
        return switch (data.getResult()) {
            case "APPROVED" -> ApprovalLookupResult.APPROVED;
            case "DECLINED" -> ApprovalLookupResult.DECLINED;
            case "NOT_FOUND" -> ApprovalLookupResult.NOT_FOUND;
            case null, default -> {
                logUnknownResult("승인 확인", data.getResult());
                yield ApprovalLookupResult.UNKNOWN;
            }
        };
    }

    @Override
    public CardCancelResult requestCancel(String cancelId, String paymentId, int cancelAmount) {
        CancelPaymentClientRequest request = CancelPaymentClientRequest.builder()
                .refundId(cancelId)
                .paymentId(paymentId)
                .cancelAmount(cancelAmount)
                .build();
        @Nullable CardCancelClientResponse data = call("카드 취소", () -> client.cancelPayment(request));
        return data == null ? CardCancelResult.UNKNOWN : toCancelResult("카드 취소", data);
    }

    @Override
    public CardCancelResult findCancel(String cancelId) {
        @Nullable CardCancelClientResponse data = call("취소 확인", () -> client.getCancel(cancelId));
        if (data == null) {
            return CardCancelResult.UNKNOWN;
        }
        return "NOT_FOUND".equals(data.getResult()) ? CardCancelResult.NOT_FOUND : toCancelResult("취소 확인", data);
    }

    private static CardCancelResult toCancelResult(String api, CardCancelClientResponse data) {
        return switch (data.getResult()) {
            case "CANCELED" -> CardCancelResult.CANCELED;
            case "CANCEL_DECLINED" -> CardCancelResult.declined(toDeclineReason(data.getDeclineReason()));
            case null, default -> {
                logUnknownResult(api, data.getResult());
                yield CardCancelResult.UNKNOWN;
            }
        };
    }

    /** 거절은 확정된 결과다. 사유를 알 수 없어도 거절로 두고 사유만 비운다(D-PAY-21). */
    private static @Nullable DeclineReason toDeclineReason(@Nullable String value) {
        @Nullable
        DeclineReason reason = Arrays.stream(DeclineReason.values())
                .filter(known -> known.name().equals(value))
                .findFirst()
                .orElse(null);
        if (reason == null) {
            log.error("카드 취소의 거절 사유가 계약과 다릅니다. 사유 없이 거절로 둡니다. 사유 {}", value);
        }
        return reason;
    }

    /** 결과를 받지 못했으면 null */
    private static <T> @Nullable T call(String api, Supplier<@Nullable ApiResponse<@Nullable T>> request) {
        try {
            @Nullable ApiResponse<@Nullable T> response = request.get();
            if (response != null && response.data() != null) {
                return response.data();
            }
            log.error("{}의 응답이 비어 있습니다. 결과를 모르는 것으로 둡니다", api);
        } catch (RemoteCallException e) {
            @Nullable Integer status = e.getStatus();
            if (status == null || status >= SERVER_ERROR) {
                log.warn("{}의 결과를 받지 못했습니다. 결과를 모르는 것으로 둡니다: {}", api, e.getMessage());
            } else {
                log.error("{}이(가) 정상이면 생기지 않는 오류로 거절됐습니다. 결과를 모르는 것으로 둡니다: {}", api, e.getMessage());
            }
        } catch (RestClientException e) {
            log.error("{}의 응답을 읽지 못했습니다. 결과를 모르는 것으로 둡니다", api, e);
        }
        return null;
    }

    private static void logUnknownResult(String api, @Nullable String result) {
        log.error("{}의 응답이 계약과 다릅니다. 결과를 모르는 것으로 둡니다. 결과 {}", api, result);
    }
}
