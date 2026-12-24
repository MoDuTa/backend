package com.moduta.report.domain.report;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** F-RPT-02~04 신고 공개 답변 이력 저장소. */
public interface ReportReplyRepository extends JpaRepository<ReportReply, ReportReplyId> {

    List<ReportReply> findByIdReportIdOrderByIdReplySeqAsc(String reportId);
}
