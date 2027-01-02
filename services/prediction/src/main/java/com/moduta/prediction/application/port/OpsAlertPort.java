package com.moduta.prediction.application.port;

import com.moduta.prediction.domain.export.ExportType;
import com.moduta.prediction.domain.refresh.AlertedCall;
import com.moduta.prediction.domain.refresh.CallAlert;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** 운영 경보 요청(EV-COM-01). 회차나 내보내기를 끝내는 트랜잭션 안에서 부른다. */
public interface OpsAlertPort {

    /**
     * 한 회차의 같은 종류를 한 건으로 요청한다.
     *
     * @param calls 해당하는 호출. API 순서대로
     */
    void requestRefreshAlert(CallAlert alert, OffsetDateTime baseAt, OffsetDateTime closedAt, List<AlertedCall> calls);

    /** 같은 자료의 내보내기가 이틀 이어 실패했다고 알린다(D-PRD-36). */
    void requestExportAlert(ExportType type, LocalDate targetDate, OffsetDateTime failedAt);
}
