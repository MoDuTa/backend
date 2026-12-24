package com.moduta.report.api.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** API-RPT-07·11 공개 답변 저장 요청. */
@Getter
@NoArgsConstructor
@SuppressWarnings("NullAway.Init")
public class SaveReportReplyRequest {

    @NotNull
    private Long version;

    @NotBlank
    private String publicReply;
}
