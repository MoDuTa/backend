package com.moduta.billing.application.pass.mapper;

import com.moduta.billing.application.pass.dto.MyPassPosition;
import com.moduta.billing.application.pass.dto.MyPassResult;
import com.moduta.billing.domain.pass.BlockReason;
import com.moduta.billing.domain.pass.Pass;
import com.moduta.billing.domain.pass.PassDisplayStatus;
import com.moduta.billing.domain.pass.PassRefund;
import com.moduta.billing.domain.pass.RefundEstimate;
import com.moduta.billing.domain.succession.SuccessionWaiting;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** F-BIL-03의 결과. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface MyPassResultMapper {

    @Mapping(target = "entryType", constant = "PASS")
    @Mapping(target = "status", source = "pass.status")
    @Mapping(target = "isRefundable", source = "estimate.refundable")
    @Mapping(target = "expectedRefundAmount", source = "estimate.amount")
    @Mapping(target = "refundRule", source = "estimate.rule")
    @Mapping(target = "refundBlockReason", source = "estimate.blockReason")
    MyPassResult toResult(Pass pass, RefundEstimate estimate, PassEntry entry);

    /** 승계 대기는 0원이고 환불하지 않는다(R-BIL-08). 만료 시각은 원래 만료 시각이다. */
    @Mapping(target = "entryType", constant = "SUCCESSION_WAITING")
    @Mapping(target = "issueType", constant = "SUCCESSION")
    @Mapping(target = "displayStatus", constant = "SUCCESSION_WAITING")
    @Mapping(target = "displayReasons", expression = "java(java.util.List.of())")
    @Mapping(target = "price", constant = "0")
    @Mapping(target = "isRefundable", constant = "false")
    @Mapping(target = "refundBlockReason", constant = "SUCCESSION_PASS")
    @Mapping(target = "expiresAt", source = "waiting.sourceExpiresAt")
    @Mapping(target = "passId", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "issuedAt", ignore = true)
    @Mapping(target = "startedAt", ignore = true)
    @Mapping(target = "expectedRefundAmount", ignore = true)
    @Mapping(target = "refundRule", ignore = true)
    @Mapping(target = "lastRefund", ignore = true)
    MyPassResult toWaiting(SuccessionWaiting waiting, WaitingEntry entry);

    MyPassResult.LastRefund toLastRefund(PassRefund refund);

    /**
     * 이용권 한 건에 붙여 보일, 조회할 때 정한 값.
     *
     * @param successionId 승계 이용권의 저장 번호
     * @param tenantName 이름을 받은 적이 없는 지자체면 null
     */
    record PassEntry(
            MyPassPosition position,
            @Nullable String successionId,
            @Nullable String tenantName,
            PassDisplayStatus displayStatus,
            List<BlockReason> displayReasons,
            @Nullable PassRefund lastRefund) {}

    /** 승계 대기 한 건에 붙여 보일 값 */
    record WaitingEntry(MyPassPosition position, @Nullable String tenantName) {}
}
