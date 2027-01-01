package com.moduta.notification.api.central.notice.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-NTF-05 공지 게시·열람·삭제 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PostNoticeRequest {
    @NotNull
    @Pattern(regexp = "GENERAL|IMPORTANT")
    private String noticeType = "";

    @NotBlank
    @Pattern(regexp = "[^\\x00]+")
    private String title = "";

    @NotBlank
    @Pattern(regexp = "[^\\x00]+")
    private String body = "";

    @Valid
    private @Nullable Audience audience;

    private @Nullable String sendValidUntil;

    @JsonAnySetter
    void unknown(String key, Object value) {
        throw new IllegalArgumentException("정의되지 않은 공지 필드입니다.");
    }

    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Audience {
        private @Nullable List<@NotNull @Pattern(regexp = "(?!000)[0-9]{3}") String> tenantIds;
        private @Nullable List<
                        @NotNull
                        @Pattern(
                                regexp =
                                        "CITIZEN|DRIVER|CENTRAL_MASTER|CENTRAL_GENERAL|TENANT_MASTER|TENANT_GENERAL|ROOT|BILLING_OPERATOR")
                        String>
                roles;
        private @Nullable List<@NotNull @Pattern(regexp = "RENTAL|BILLING") String> sources;

        // 역할·지역의 오타를 무제한 열람으로 해석하지 않는다.
        @JsonAnySetter
        void unknown(String key, Object value) {
            throw new IllegalArgumentException("정의되지 않은 공지 범위입니다.");
        }
    }
}
