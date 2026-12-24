package com.moduta.report.domain.report;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** F-RPT-01~09 신고 원장 저장소. */
public interface ReportRepository extends JpaRepository<Report, String>, ReportRepositoryCustom {

    Optional<Report> findByReporterIdAndRequestKey(String reporterId, String requestKey);

    long countByStatusInAndIntakeStatus(Iterable<ReportStatus> statuses, IntakeStatus intakeStatus);

    long countByIntakeStatus(IntakeStatus intakeStatus);
}
