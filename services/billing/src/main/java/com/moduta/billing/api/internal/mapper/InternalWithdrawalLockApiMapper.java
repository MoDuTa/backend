package com.moduta.billing.api.internal.mapper;

import com.moduta.billing.api.internal.dto.LockWithdrawalRequest;
import com.moduta.billing.api.internal.dto.LockWithdrawalResponse;
import com.moduta.billing.application.withdrawal.dto.LockWithdrawalCommand;
import com.moduta.billing.application.withdrawal.dto.LockWithdrawalResult;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-BIL-23의 요청과 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalWithdrawalLockApiMapper {

    LockWithdrawalCommand toCommand(LockWithdrawalRequest request);

    LockWithdrawalResponse toResponse(LockWithdrawalResult result);
}
