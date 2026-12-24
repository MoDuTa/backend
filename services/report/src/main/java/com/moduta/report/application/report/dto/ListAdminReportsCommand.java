package com.moduta.report.application.report.dto;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.user.UserRole;
import com.moduta.report.application.report.AdminAccessScope;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportType;
import java.time.LocalDate;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-02 관리자·중앙 MASTER 신고 목록 조회 입력. */
@Getter
@Builder
public class ListAdminReportsCommand {

    private final AdminAccessScope scope;
    private final UserRole actorRole;
    private final @Nullable TenantId actorTenantId;
    private final @Nullable ReportStatus status;
    private final @Nullable ReportType reportType;
    private final @Nullable LocalDate receivedFrom;
    private final @Nullable LocalDate receivedTo;
    private final @Nullable String bikeNo;
    private final @Nullable Boolean longPendingOnly;
    private final @Nullable String cursor;
    private final @Nullable Integer size;
}
