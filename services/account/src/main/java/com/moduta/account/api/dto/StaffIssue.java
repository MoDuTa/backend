package com.moduta.account.api.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.moduta.account.api.StrictStaffStringDeserializer;
import jakarta.validation.constraints.*;
import java.time.Instant;
import lombok.*;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.annotation.JsonDeserialize;

/** F-ACC-11 관리자 계정 발급, F-ACC-14 배송기사 계정 발급. 구역마다 다른 요청·응답 항목. */
public final class StaffIssue {
    private StaffIssue() {}

    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class MasterRequest {
        @JsonDeserialize(using = StrictStaffStringDeserializer.class)
        @NotBlank
        @Size(min = 2, max = 30)
        private String name = "";
    }

    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class NumberedRequest extends MasterRequest {
        @JsonDeserialize(using = StrictStaffStringDeserializer.class)
        @NotBlank
        @Size(min = 36, max = 36)
        private String issueRequestId = "";
    }

    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static final class CentralRequest extends NumberedRequest {
        @JsonDeserialize(using = StrictStaffStringDeserializer.class)
        @NotBlank
        private String roleCode = "";
    }

    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static final class DriverRequest extends NumberedRequest {
        @JsonDeserialize(using = StrictStaffStringDeserializer.class)
        @NotBlank
        @Pattern(regexp = "[0-9]{10,11}")
        private String phone = "";
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class MasterResponse {
        private final String accountId;
        private final String loginId;
        private final String name;
        private final String temporaryPassword;

        @JsonFormat(
                shape = JsonFormat.Shape.STRING,
                timezone = "Asia/Seoul",
                pattern = "yyyy-MM-dd'T'HH:mm:ss.SSSSSSXXX")
        private final Instant temporaryExpiresAt;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class AdminResponse {
        private final String result;
        private final String accountId;
        private final String loginId;
        private final String name;
        private final @Nullable String temporaryPassword;

        @JsonFormat(
                shape = JsonFormat.Shape.STRING,
                timezone = "Asia/Seoul",
                pattern = "yyyy-MM-dd'T'HH:mm:ss.SSSSSSXXX")
        private final @Nullable Instant temporaryExpiresAt;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class DriverResponse {
        private final String result;
        private final String driverId;
        private final String loginId;
        private final String name;
        private final @Nullable String temporaryPassword;

        @JsonFormat(
                shape = JsonFormat.Shape.STRING,
                timezone = "Asia/Seoul",
                pattern = "yyyy-MM-dd'T'HH:mm:ss.SSSSSSXXX")
        private final @Nullable Instant temporaryExpiresAt;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class CentralResponse {
        private final String result;
        private final String accountId;
        private final String loginId;
        private final String roleCode;
        private final String name;
        private final @Nullable String temporaryPassword;

        @JsonFormat(
                shape = JsonFormat.Shape.STRING,
                timezone = "Asia/Seoul",
                pattern = "yyyy-MM-dd'T'HH:mm:ss.SSSSSSXXX")
        private final @Nullable Instant temporaryExpiresAt;
    }
}
