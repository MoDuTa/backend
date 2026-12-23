package com.moduta.simulator.api.internal.mapper;

import com.moduta.simulator.api.internal.dto.ApprovePaymentRequest;
import com.moduta.simulator.api.internal.dto.ApprovePaymentResponse;
import com.moduta.simulator.api.internal.dto.CancelPaymentRequest;
import com.moduta.simulator.api.internal.dto.CancelPaymentResponse;
import com.moduta.simulator.api.internal.dto.GetMockCancelResponse;
import com.moduta.simulator.api.internal.dto.GetMockPaymentResponse;
import com.moduta.simulator.application.pg.dto.ApprovePaymentCommand;
import com.moduta.simulator.application.pg.dto.ApprovePaymentResult;
import com.moduta.simulator.application.pg.dto.CancelPaymentCommand;
import com.moduta.simulator.application.pg.dto.CancelPaymentResult;
import com.moduta.simulator.application.pg.dto.GetMockCancelResult;
import com.moduta.simulator.application.pg.dto.GetMockPaymentResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-SIM-16~19의 요청과 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalPgApiMapper {

    ApprovePaymentCommand toCommand(ApprovePaymentRequest request);

    CancelPaymentCommand toCommand(CancelPaymentRequest request);

    ApprovePaymentResponse toResponse(ApprovePaymentResult result);

    CancelPaymentResponse toResponse(CancelPaymentResult result);

    GetMockPaymentResponse toResponse(GetMockPaymentResult result);

    GetMockCancelResponse toResponse(GetMockCancelResult result);

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
