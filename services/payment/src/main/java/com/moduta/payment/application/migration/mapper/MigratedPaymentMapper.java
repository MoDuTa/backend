package com.moduta.payment.application.migration.mapper;

import com.moduta.payment.application.migration.dto.MigratedPaymentResult;
import com.moduta.payment.application.migration.dto.SaveMigratedPaymentCommand;
import com.moduta.payment.domain.migration.MigratedPayment;
import java.time.OffsetDateTime;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** 받은 기존 서비스 결제를 저장할 값으로, 저장한 값을 기능의 결과로 바꾼다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface MigratedPaymentMapper {

    @Mapping(target = "status", ignore = true)
    MigratedPayment toPayment(
            SaveMigratedPaymentCommand command, String paymentId, String contentHash, OffsetDateTime savedAt);

    MigratedPaymentResult toResult(MigratedPayment payment);
}
