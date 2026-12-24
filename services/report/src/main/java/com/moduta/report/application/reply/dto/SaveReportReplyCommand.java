package com.moduta.report.application.reply.dto;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.user.UserRole;
import com.moduta.report.application.report.AdminAccessScope;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-03 공개 답변 단독 저장 입력. */
@Getter
@Builder
public class SaveReportReplyCommand {

    private final AdminAccessScope scope;
    private final String actorId;
    private final UserRole actorRole;
    private final @Nullable TenantId actorTenantId;
    private final String requestId;
    private final String reportId;
    private final long version;
    private final String publicReply;
}
