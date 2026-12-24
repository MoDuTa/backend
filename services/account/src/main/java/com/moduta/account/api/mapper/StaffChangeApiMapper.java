package com.moduta.account.api.mapper;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moduta.account.application.staff.ReissueStaffPassword.Result;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;
import org.mapstruct.*;

/** F-ACC-16 배송기사 임시 비밀번호 재발급. 기사 응답에는 담당자 이름을 노출하지 않는다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface StaffChangeApiMapper {
    @lombok.Builder
    record Driver(
            String result,
            String driverId,
            String loginId,
            @Nullable String temporaryPassword,
            @Nullable OffsetDateTime temporaryExpiresAt,
            @JsonProperty("isPasswordWithheld") boolean isPasswordWithheld) {
        @Override
        public String toString() {
            return "DriverChange[" + result + "]";
        }
    }

    @Mapping(target = "driverId", source = "accountId")
    Driver driver(Result result);
}
