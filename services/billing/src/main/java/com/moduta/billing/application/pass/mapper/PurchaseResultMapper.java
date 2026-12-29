package com.moduta.billing.application.pass.mapper;

import com.moduta.billing.application.pass.dto.PurchasePassResult;
import com.moduta.billing.domain.copy.CurrentPolicy;
import com.moduta.billing.domain.pass.PurchaseOrder;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** F-BIL-02의 결과. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface PurchaseResultMapper {

    @Mapping(target = "result", constant = PurchasePassResult.ORDERED)
    @Mapping(target = "isDelayGuided", source = "order.awaitingPaymentId")
    @Mapping(target = "changeSeq", ignore = true)
    @Mapping(target = "currentTerms", ignore = true)
    PurchasePassResult toOrdered(PurchaseOrder order, Issuance issuance);

    @Mapping(target = "result", constant = PurchasePassResult.TERMS_CHANGED)
    @Mapping(target = "isCreated", constant = "false")
    @Mapping(target = "changeSeq", source = "policy.changeSeq")
    @Mapping(target = "currentTerms", source = "policy")
    @Mapping(target = "orderId", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "price", ignore = true)
    @Mapping(target = "paymentId", ignore = true)
    @Mapping(target = "isDelayGuided", ignore = true)
    @Mapping(target = "passId", ignore = true)
    @Mapping(target = "cancelReason", ignore = true)
    PurchasePassResult toTermsChanged(CurrentPolicy policy);

    @Mapping(target = "price", source = "product.price")
    @Mapping(target = "rideMinutes", source = "product.rideMinutes")
    @Mapping(target = "validDays", source = "product.validDays")
    @Mapping(target = "isOnSale", source = "product.isOnSale")
    PurchasePassResult.Terms toTerms(CurrentPolicy policy);

    /**
     * 주문과 함께 답할 값.
     *
     * @param passId 이 주문으로 발급한 이용권. 발급 전이면 null
     * @param isCreated 이번 요청으로 주문을 만들었는지
     */
    record Issuance(@Nullable String passId, boolean isCreated) {}
}
