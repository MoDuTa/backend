package com.moduta.billing.infra.client.payment;

import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.infra.client.payment.dto.CreatePaymentClientRequest;
import com.moduta.billing.infra.client.payment.dto.CreatePaymentClientResponse;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/** payment의 결제 생성(API-PAY-07). 응답을 옮기는 방법은 API 명세서 2.2와 3.7을 따른다. */
@Slf4j
@Component
@RequiredArgsConstructor
class PaymentClientAdapter implements PaymentPort {

    private static final String PASS_PURCHASE = "PASS_PURCHASE";
    private static final int BAD_REQUEST = 400;
    private static final int SERVER_ERROR = 500;
    private static final Set<String> OPEN = Set.of("PENDING", "APPROVING");

    private final PaymentClient client;

    @Override
    public Creation createForPass(String orderId, String userId, String tenantId, int amount) {
        CreatePaymentClientRequest request = CreatePaymentClientRequest.builder()
                .sourceType(PASS_PURCHASE)
                .sourceId(orderId)
                .userId(userId)
                .tenantId(tenantId)
                .items(List.of(new CreatePaymentClientRequest.Item("PASS", orderId, amount)))
                .build();
        try {
            @Nullable ApiResponse<@Nullable CreatePaymentClientResponse> response = client.createPayment(request);
            return toCreation(orderId, response == null ? null : response.data());
        } catch (RemoteCallException e) {
            return toCreation(orderId, e);
        } catch (RestClientException | IllegalArgumentException e) {
            log.error("결제 생성의 응답이 계약과 달라 확인 중으로 둡니다. 주문 {}", orderId, e);
            return new Unconfirmed();
        }
    }

    private static Creation toCreation(String orderId, @Nullable CreatePaymentClientResponse data) {
        if (data == null || !PASS_PURCHASE.equals(data.getSourceType()) || !orderId.equals(data.getSourceId())) {
            throw new IllegalArgumentException("다른 주문의 결제가 왔습니다");
        }
        @Nullable String status = data.getStatus();
        if (status == null || !OPEN.contains(status)) {
            return new Closed(toResult(data));
        }
        @Nullable String paymentId = data.getPaymentId();
        if (paymentId == null || paymentId.isBlank()) {
            throw new IllegalArgumentException("결제 번호가 없습니다");
        }
        return new Created(paymentId);
    }

    private static ApplyPaymentResultCommand toResult(CreatePaymentClientResponse data) {
        @Nullable List<CreatePaymentClientResponse.Item> items = data.getItems();
        return ApplyPaymentResultCommand.of(
                data.getPaymentId(),
                data.getSourceId(),
                data.getUserId(),
                data.getTenantId(),
                data.getStatus(),
                data.getClosedAt(),
                items == null
                        ? null
                        : items.stream().map(PaymentClientAdapter::toItem).toList());
    }

    private static ApplyPaymentResultCommand.Item toItem(CreatePaymentClientResponse.Item item) {
        return ApplyPaymentResultCommand.Item.of(
                item.getPaymentItemId(), item.getItemType(), item.getSourceItemId(), item.getAmount());
    }

    /** 만들지 않은 것이 확실한 거절만 불성립으로 본다. 그 밖에는 만들어졌을 수 있어 같은 번호로 다시 확인한다(R-BIL-06). */
    private static Creation toCreation(String orderId, RemoteCallException e) {
        @Nullable Integer status = e.getStatus();
        if (e.hasCode("PAY_SOURCE_CONFLICT") || (status != null && status == BAD_REQUEST)) {
            log.error("결제 생성이 정상이면 생기지 않는 오류로 거절돼 주문을 취소합니다. 주문 {}: {}", orderId, e.getMessage());
            return new Rejected();
        }
        if (status == null || status >= SERVER_ERROR) {
            log.warn("결제 생성의 응답을 받지 못해 확인 중으로 둡니다. 주문 {}: {}", orderId, e.getMessage());
        } else {
            log.error("결제 생성이 정상이면 생기지 않는 오류로 실패해 확인 중으로 둡니다. 주문 {}: {}", orderId, e.getMessage());
        }
        return new Unconfirmed();
    }
}
