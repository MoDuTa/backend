package com.moduta.rental.central.api.internal.mapper;

import com.moduta.rental.central.api.internal.dto.LockWithdrawalRequest;
import com.moduta.rental.central.api.internal.dto.LockWithdrawalResponse;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalCommand;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalResult;
import com.moduta.rental.central.domain.withdrawal.LockRejectCode;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-51의 요청과 응답. 거절 사유가 없으면 잠근 것이다. */
@Mapper(
        imports = LockRejectCode.class,
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalWithdrawalLockApiMapper {

    LockWithdrawalCommand toCommand(LockWithdrawalRequest request);

    @Mapping(target = "result", expression = "java(result.rejectCode() == null ? \"LOCKED\" : \"REJECTED\")")
    @Mapping(target = "finalResult", expression = "java(result.rejectCode() == LockRejectCode.ALREADY_RELEASED)")
    LockWithdrawalResponse toResponse(LockWithdrawalResult result);

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
