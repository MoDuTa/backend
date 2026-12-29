package com.moduta.payment.api.internal.mapper;

import com.moduta.payment.api.internal.dto.DailyRefundResponse;
import com.moduta.payment.api.internal.dto.DailyRefundSummaryResponse;
import com.moduta.payment.api.internal.dto.MonthlyRecordResponse;
import com.moduta.payment.api.internal.dto.MonthlySummaryResponse;
import com.moduta.payment.api.internal.dto.MonthlyTenantsResponse;
import com.moduta.payment.application.reconciliation.dto.DailyRefundResult;
import com.moduta.payment.application.reconciliation.dto.DailyRefundSummaryResult;
import com.moduta.payment.application.reconciliation.dto.MonthlyRecordResult;
import com.moduta.payment.application.reconciliation.dto.MonthlySummaryResult;
import com.moduta.payment.application.reconciliation.dto.MonthlyTenantsResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-PAY-10~14의 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalReconciliationApiMapper {

    MonthlyTenantsResponse toResponse(MonthlyTenantsResult result);

    MonthlySummaryResponse toResponse(MonthlySummaryResult result);

    MonthlyRecordResponse toResponse(MonthlyRecordResult result);

    DailyRefundSummaryResponse toResponse(DailyRefundSummaryResult result);

    DailyRefundResponse toResponse(DailyRefundResult result);

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
