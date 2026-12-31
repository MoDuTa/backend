package com.moduta.billing.api.me.mapper;

import com.moduta.billing.api.me.dto.CheckPurchaseEligibilityResponse;
import com.moduta.billing.api.me.dto.GetPassGuideResponse;
import com.moduta.billing.api.me.dto.MyPassResponse;
import com.moduta.billing.api.me.dto.PurchasePassRequest;
import com.moduta.billing.api.me.dto.PurchasePassResponse;
import com.moduta.billing.api.me.dto.RefundPassResponse;
import com.moduta.billing.application.pass.dto.MyPassResult;
import com.moduta.billing.application.pass.dto.PassGuideResult;
import com.moduta.billing.application.pass.dto.PurchaseEligibilityResult;
import com.moduta.billing.application.pass.dto.PurchasePassCommand;
import com.moduta.billing.application.pass.dto.PurchasePassResult;
import com.moduta.billing.application.pass.dto.RefundPassCommand;
import com.moduta.billing.application.pass.dto.RefundPassResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-BIL-01~05의 요청과 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface MePassApiMapper {

    CheckPurchaseEligibilityResponse toEligibilityResponse(PurchaseEligibilityResult result);

    PurchasePassCommand toCommand(String userId, String requestKey, PurchasePassRequest request);

    PurchasePassResponse toPurchaseResponse(PurchasePassResult result);

    MyPassResponse toResponse(MyPassResult result);

    GetPassGuideResponse toGuideResponse(PassGuideResult result);

    RefundPassCommand toRefundCommand(String userId, String requestKey, String passId);

    RefundPassResponse toRefundResponse(RefundPassResult result);

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
