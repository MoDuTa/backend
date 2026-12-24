package com.moduta.report.domain.report;

import org.springframework.data.jpa.repository.JpaRepository;

/** F-RPT-01·07·09 신고별 알림 요청 기록 저장소. */
public interface ReportNoticeRepository
        extends JpaRepository<ReportNotice, ReportNoticeId>, ReportNoticeRepositoryCustom {}
