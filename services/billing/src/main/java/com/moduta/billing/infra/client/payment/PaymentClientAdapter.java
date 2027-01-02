package com.moduta.billing.infra.client.payment;

import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Completed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Failed;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.infra.client.payment.dto.CreatePaymentClientRequest;
import com.moduta.billing.infra.client.payment.dto.CreatePaymentClientResponse;
import com.moduta.billing.infra.client.payment.dto.RequestRefundClientRequest;
import com.moduta.billing.infra.client.payment.dto.RequestRefundClientResponse;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/** payment의 결제 생성(API-PAY-07)과 환불(API-PAY-08). 응답을 옮기는 방법은 API 명세서 2.2와 3.7을 따른다. */
@Slf4j
@Component
@RequiredArgsConstructor
class PaymentClientAdapter implements PaymentPort {

    private static final String PASS_PURCHASE = "PASS_PURCHASE";
    private static final String PASS = "PASS";
    private static final String ARREARS_PAYMENT = "ARREARS_PAYMENT";
    private static final String ARREARS = "ARREARS";
    private static final int BAD_REQUEST = 400;
    private static final int SERVER_ERROR = 500;
    private static final Set<String> OPEN = Set.of("PENDING", "APPROVING");

    /** 환불하지 않는 것이 확실한 거절. 그 밖에는 환불됐을 수 있어 같은 번호로 다시 확인한다(API 명세서 3.7) */
    private static final List<String> REFUND_REJECTIONS = List.of(
            "PAY_PAYMENT_NOT_FOUND",
            "PAY_PAYMENT_ITEM_NOT_FOUND",
            "PAY_PAYMENT_NOT_SUCCEEDED",
            "PAY_REFUND_EXCEEDS_BALANCE",
            "PAY_REFUND_REASON_CONFLICT",
            "PAY_INVALID_INPUT");

    private final PaymentClient client;

    @Override
    public Creation createForPass(String orderId, String userId, String tenantId, int amount) {
        return create(CreatePaymentClientRequest.builder()
                .sourceType(PASS_PURCHASE)
                .sourceId(orderId)
                .userId(userId)
                .tenantId(tenantId)
                .items(List.of(new CreatePaymentClientRequest.Item(PASS, orderId, amount)))
                .build());
    }

    @Override
    public Creation createForArrears(String requestId, String userId, String tenantId, List<ArrearsItem> items) {
        return create(CreatePaymentClientRequest.builder()
                .sourceType(ARREARS_PAYMENT)
                .sourceId(requestId)
                .userId(userId)
                .tenantId(tenantId)
                .items(items.stream()
                        .map(item -> new CreatePaymentClientRequest.Item(ARREARS, item.arrearsId(), item.amount()))
                        .toList())
                .build());
    }

    private Creation create(CreatePaymentClientRequest request) {
        try {
            @Nullable ApiResponse<@Nullable CreatePaymentClientResponse> response = client.createPayment(request);
            return toCreation(request, response == null ? null : response.data());
        } catch (RemoteCallException e) {
            return toCreation(request.getSourceId(), e);
        } catch (RestClientException | IllegalArgumentException e) {
            log.error("결제 생성의 응답이 계약과 달라 확인 중으로 둡니다. 원 업무 {}", request.getSourceId(), e);
            return new Unconfirmed();
        }
    }

    private static Creation toCreation(CreatePaymentClientRequest request, @Nullable CreatePaymentClientResponse data) {
        if (data == null
                || !request.getSourceType().equals(data.getSourceType())
                || !request.getSourceId().equals(data.getSourceId())) {
            throw new IllegalArgumentException("다른 원 업무의 결제가 왔습니다");
        }
        List<ApplyPaymentResultCommand.Item> items = toItems(data.getItems());
        @Nullable String status = data.getStatus();
        if (status == null || !OPEN.contains(status)) {
            // 요청과 맞지 않으면 반영하지 않고 사람이 확인할 건으로 남긴다(F-BIL-18 E1)
            return new Closed(toResult(data, items));
        }
        @Nullable String paymentId = data.getPaymentId();
        if (paymentId == null || paymentId.isBlank()) {
            throw new IllegalArgumentException("결제 번호가 없습니다");
        }
        if (!isRequested(request, data, items)) {
            throw new IllegalArgumentException("결제의 회원, 지자체, 항목이 요청과 다릅니다: " + paymentId);
        }
        return new Created(paymentId);
    }

    /** 다른 내용의 결제 번호를 시민에게 주면 다른 금액을 승인하게 된다. 항목의 순서는 보지 않는다. */
    private static boolean isRequested(
            CreatePaymentClientRequest request,
            CreatePaymentClientResponse data,
            List<ApplyPaymentResultCommand.Item> items) {
        return request.getUserId().equals(data.getUserId())
                && request.getTenantId().equals(data.getTenantId())
                && items.size() == request.getItems().size()
                && items.stream()
                        .map(item -> new CreatePaymentClientRequest.Item(
                                item.itemType(), item.sourceItemId(), item.amount()))
                        .collect(Collectors.toSet())
                        .equals(Set.copyOf(request.getItems()));
    }

    private static ApplyPaymentResultCommand toResult(
            CreatePaymentClientResponse data, List<ApplyPaymentResultCommand.Item> items) {
        return ApplyPaymentResultCommand.of(
                data.getPaymentId(),
                data.getSourceId(),
                data.getUserId(),
                data.getTenantId(),
                data.getStatus(),
                data.getClosedAt(),
                items);
    }

    private static List<ApplyPaymentResultCommand.Item> toItems(
            @Nullable List<CreatePaymentClientResponse.@Nullable Item> items) {
        if (items == null) {
            throw new IllegalArgumentException("결제 항목이 없습니다");
        }
        return items.stream().map(PaymentClientAdapter::toItem).toList();
    }

    private static ApplyPaymentResultCommand.Item toItem(CreatePaymentClientResponse.@Nullable Item item) {
        if (item == null) {
            throw new IllegalArgumentException("빈 결제 항목이 왔습니다");
        }
        return ApplyPaymentResultCommand.Item.of(
                item.getPaymentItemId(), item.getItemType(), item.getSourceItemId(), item.getAmount());
    }

    /** 만들지 않은 것이 확실한 거절만 불성립으로 본다. 그 밖에는 만들어졌을 수 있어 같은 번호로 다시 확인한다(R-BIL-06). */
    private static Creation toCreation(String sourceId, RemoteCallException e) {
        @Nullable Integer status = e.getStatus();
        if (e.hasCode("PAY_SOURCE_CONFLICT") || (status != null && status == BAD_REQUEST)) {
            log.error("결제 생성이 정상이면 생기지 않는 오류로 거절돼 끝냅니다. 원 업무 {}: {}", sourceId, e.getMessage());
            return new Rejected();
        }
        if (status == null || status >= SERVER_ERROR) {
            log.warn("결제 생성의 응답을 받지 못해 확인 중으로 둡니다. 원 업무 {}: {}", sourceId, e.getMessage());
        } else {
            log.error("결제 생성이 정상이면 생기지 않는 오류로 실패해 확인 중으로 둡니다. 원 업무 {}: {}", sourceId, e.getMessage());
        }
        return new Unconfirmed();
    }

    @Override
    public Optional<ApplyRefundResultCommand> requestRefund(
            String refundReasonId, String paymentId, String paymentItemId, int amount) {
        RequestRefundClientRequest request = RequestRefundClientRequest.builder()
                .refundReasonId(refundReasonId)
                .paymentId(paymentId)
                .paymentItemId(paymentItemId)
                .amount(amount)
                .build();
        try {
            @Nullable ApiResponse<@Nullable RequestRefundClientResponse> response = client.requestRefund(request);
            return toRefundResult(request, response == null ? null : response.data());
        } catch (RemoteCallException e) {
            return toRefundResult(request, e);
        } catch (RestClientException | IllegalArgumentException e) {
            log.error("환불 요청의 응답이 계약과 달라 확인 중으로 둡니다. 환불 사유 {}", refundReasonId, e);
            return Optional.empty();
        }
    }

    private static Optional<ApplyRefundResultCommand> toRefundResult(
            RequestRefundClientRequest request, @Nullable RequestRefundClientResponse data) {
        if (data == null || !request.getRefundReasonId().equals(data.getRefundReasonId())) {
            throw new IllegalArgumentException("다른 환불 사유의 환불이 왔습니다");
        }
        @Nullable String status = data.getStatus();
        ApplyRefundResultCommand.Outcome outcome = switch (status == null ? "" : status) {
            case "PROCESSING" -> null;
            case "COMPLETED" ->
                Completed.of(
                        data.getRefundId(),
                        data.getAmount(),
                        data.getCardCancelAmount(),
                        data.getMileageRestoreAmount(),
                        data.getCompletedAt());
            case "FAILED" ->
                Failed.of(data.getRefundId(), data.getAmount(), data.getFailReason(), data.getDeclineReason());
            default -> throw new IllegalArgumentException("모르는 환불 상태입니다: " + status);
        };
        return outcome == null
                ? Optional.empty()
                : Optional.of(ApplyRefundResultCommand.of(
                        data.getRefundReasonId(), data.getPaymentId(), data.getPaymentItemId(), null, null, outcome));
    }

    private static Optional<ApplyRefundResultCommand> toRefundResult(
            RequestRefundClientRequest request, RemoteCallException e) {
        Optional<String> rejection =
                REFUND_REJECTIONS.stream().filter(e::hasCode).findFirst();
        if (rejection.isPresent()) {
            log.error("환불 요청이 정상이면 생기지 않는 오류로 거절됐습니다. 환불 사유 {}: {}", request.getRefundReasonId(), e.getMessage());
            return Optional.of(ApplyRefundResultCommand.of(
                    request.getRefundReasonId(),
                    request.getPaymentId(),
                    request.getPaymentItemId(),
                    null,
                    null,
                    Failed.rejected(rejection.get())));
        }
        log.warn("환불 요청의 결과를 알 수 없어 확인 중으로 둡니다. 환불 사유 {}: {}", request.getRefundReasonId(), e.getMessage());
        return Optional.empty();
    }
}
