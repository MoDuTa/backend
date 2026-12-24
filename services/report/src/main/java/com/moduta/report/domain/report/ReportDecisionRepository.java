package com.moduta.report.domain.report;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** F-RPT-02·03 신고 처리 결정 저장소. */
public interface ReportDecisionRepository
        extends JpaRepository<ReportDecision, String>, ReportDecisionRepositoryCustom {

    List<ReportDecision> findByReportIdOrderByDecidedAtAsc(String reportId);

    Optional<ReportDecision> findByReportIdAndStatus(String reportId, DecisionStatus status);
}
