package com.moduta.billing.api.admin.mapper;

import com.moduta.billing.api.admin.dto.ArrearsUsersResponse;
import com.moduta.billing.api.admin.dto.ReceivableResponse;
import com.moduta.billing.api.admin.dto.TenantRentalChargeResponse;
import com.moduta.billing.api.admin.dto.UserArrearsResponse;
import com.moduta.billing.application.arrears.dto.ArrearsResult;
import com.moduta.billing.application.arrears.dto.ArrearsUserResult;
import com.moduta.billing.application.arrears.dto.ArrearsUsersResult;
import com.moduta.billing.application.arrears.dto.ReceivableResult;
import com.moduta.billing.application.arrears.dto.UserArrearsResult;
import com.moduta.billing.application.charge.dto.RentalChargeResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-BIL-09·11~13의 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface AdminArrearsApiMapper {

    TenantRentalChargeResponse toResponse(RentalChargeResult result);

    default ArrearsUsersResponse toResponse(ArrearsUsersResult result) {
        return ArrearsUsersResponse.builder()
                .receivable(toTotal(result.getReceivable()))
                .users(result.getPage().items().stream().map(this::toUser).toList())
                .userVerifyToken(result.getVerification().token())
                .userVerifyExpiresAt(toKoreanTime(result.getVerification().expiresAt()))
                .build();
    }

    default UserArrearsResponse toResponse(UserArrearsResult result) {
        return UserArrearsResponse.builder()
                .userId(result.getUserId())
                .items(result.getPage().items().stream().map(this::toItem).toList())
                .userVerifyToken(result.getVerification().token())
                .userVerifyExpiresAt(toKoreanTime(result.getVerification().expiresAt()))
                .build();
    }

    ArrearsUsersResponse.Receivable toTotal(ReceivableResult result);

    ArrearsUsersResponse.User toUser(ArrearsUserResult result);

    UserArrearsResponse.Item toItem(ArrearsResult result);

    ReceivableResponse toResponse(ReceivableResult result);

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
