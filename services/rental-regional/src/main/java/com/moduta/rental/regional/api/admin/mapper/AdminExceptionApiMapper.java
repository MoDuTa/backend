package com.moduta.rental.regional.api.admin.mapper;

import com.moduta.rental.regional.api.admin.dto.CloseAnomalyRequest;
import com.moduta.rental.regional.api.admin.dto.CloseAnomalyResponse;
import com.moduta.rental.regional.api.admin.dto.ConfirmPendingFeeRequest;
import com.moduta.rental.regional.api.admin.dto.ConfirmPendingFeeResponse;
import com.moduta.rental.regional.api.admin.dto.ListExceptionsResponse;
import com.moduta.rental.regional.application.anomaly.dto.CloseAnomalyCommand;
import com.moduta.rental.regional.application.anomaly.dto.CloseAnomalyResult;
import com.moduta.rental.regional.application.anomaly.dto.ConfirmPendingFeeCommand;
import com.moduta.rental.regional.domain.anomaly.ExceptionItem;
import com.moduta.rental.regional.domain.rental.FirstFee;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-18~20의 요청과 응답 */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface AdminExceptionApiMapper {

    ListExceptionsResponse toResponse(ExceptionItem item);

    CloseAnomalyCommand toCommand(
            String anomalyId, String adminId, boolean isCentralMaster, CloseAnomalyRequest request);

    CloseAnomalyResponse toResponse(CloseAnomalyResult result);

    ConfirmPendingFeeCommand toCommand(
            String anomalyId, String adminId, boolean isCentralMaster, ConfirmPendingFeeRequest request);

    @Mapping(target = "feeRevision", expression = "java(FirstFee.REVISION)")
    @Mapping(target = "feeAmount", source = "amount")
    ConfirmPendingFeeResponse toResponse(FirstFee fee);

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
