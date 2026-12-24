package com.moduta.account.api.mapper;

import com.moduta.account.application.staff.StaffRow;
import java.time.OffsetDateTime;
import lombok.Builder;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** F-ACC-12 관리자 계정 조회, F-ACC-15 배송기사 계정 조회. 경로별 공개 필드만 응답한다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface StaffLookupMapper {
    @Builder
    record Summary(
            String accountId,
            String loginId,
            String name,
            String roleCode,
            String status,
            boolean isChangeRequired,
            OffsetDateTime issuedAt) {
        @Override
        public String toString() {
            return "Summary[redacted]";
        }
    }

    @Builder
    record CentralSummary(
            String accountId,
            String loginId,
            String name,
            String roleCode,
            @Nullable String tenantId,
            String status,
            boolean isChangeRequired,
            OffsetDateTime issuedAt) {
        @Override
        public String toString() {
            return "CentralSummary[redacted]";
        }
    }

    @Builder
    record Admin(
            String accountId,
            String loginId,
            String name,
            String roleCode,
            @Nullable String tenantId,
            String status,
            @Nullable String stopReason,
            boolean isChangeRequired,
            @Nullable OffsetDateTime temporaryExpiresAt,
            OffsetDateTime issuedAt,
            OffsetDateTime updatedAt,
            @Nullable Long stateVersion) {
        @Override
        public String toString() {
            return "Admin[redacted]";
        }
    }

    @Builder
    record Operator(
            String accountId,
            String loginId,
            String name,
            String roleCode,
            String status,
            @Nullable String stopReason,
            boolean isChangeRequired,
            @Nullable OffsetDateTime temporaryExpiresAt,
            OffsetDateTime issuedAt,
            OffsetDateTime updatedAt,
            long stateVersion) {
        @Override
        public String toString() {
            return "Operator[redacted]";
        }
    }

    @Builder
    record DriverSummary(
            String driverId,
            String loginId,
            String name,
            String phone,
            String status,
            boolean isChangeRequired,
            OffsetDateTime issuedAt) {
        @Override
        public String toString() {
            return "DriverSummary[redacted]";
        }
    }

    @Builder
    record Driver(
            String driverId,
            String loginId,
            String name,
            String phone,
            String status,
            @Nullable String stopReason,
            boolean isChangeRequired,
            @Nullable OffsetDateTime temporaryExpiresAt,
            OffsetDateTime issuedAt,
            OffsetDateTime updatedAt,
            @Nullable String currentStopRequestId,
            StaffRow.@Nullable Stop lastStopRequest) {
        @Override
        public String toString() {
            return "Driver[redacted]";
        }
    }

    Summary summary(StaffRow row);

    CentralSummary centralSummary(StaffRow row);

    Admin admin(StaffRow row);

    Operator operator(StaffRow row);

    @Mapping(target = "driverId", source = "accountId")
    DriverSummary driverSummary(StaffRow row);

    @Mapping(target = "driverId", source = "accountId")
    Driver driver(StaffRow row);
}
