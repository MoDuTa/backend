package com.moduta.payment.api.internal.mapper;

import com.moduta.payment.api.internal.dto.FindMigratedPaymentsResponse;
import com.moduta.payment.api.internal.dto.MigratedPaymentResponse;
import com.moduta.payment.api.internal.dto.SaveMigratedPaymentRequest;
import com.moduta.payment.api.internal.dto.SaveMigratedPaymentResponse;
import com.moduta.payment.application.migration.dto.FindMigratedPaymentsResult;
import com.moduta.payment.application.migration.dto.MigratedPaymentResult;
import com.moduta.payment.application.migration.dto.SaveMigratedPaymentCommand;
import com.moduta.payment.application.migration.dto.SaveMigratedPaymentResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-PAY-15·16의 요청과 응답. 저장한 값이 없으면 빈 값이 아니라 null로 답한다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalMigratedPaymentApiMapper {

    SaveMigratedPaymentCommand toCommand(SaveMigratedPaymentRequest request);

    @Mapping(target = "paymentId", source = "saved", qualifiedByName = "paymentId")
    SaveMigratedPaymentResponse toResponse(SaveMigratedPaymentResult result);

    default FindMigratedPaymentsResponse toResponse(List<FindMigratedPaymentsResult> results) {
        return FindMigratedPaymentsResponse.builder()
                .items(results.stream().map(this::toItem).toList())
                .build();
    }

    @Mapping(target = "paymentId", source = "saved", qualifiedByName = "paymentId")
    FindMigratedPaymentsResponse.Item toItem(FindMigratedPaymentsResult result);

    MigratedPaymentResponse toSaved(MigratedPaymentResult saved);

    @Named("paymentId")
    default @Nullable String toPaymentId(@Nullable MigratedPaymentResult saved) {
        return saved == null ? null : saved.getPaymentId();
    }

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
