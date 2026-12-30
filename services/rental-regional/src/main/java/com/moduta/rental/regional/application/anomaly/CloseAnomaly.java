package com.moduta.rental.regional.application.anomaly;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.anomaly.dto.CloseAnomalyCommand;
import com.moduta.rental.regional.application.anomaly.dto.CloseAnomalyResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyState;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.anomaly.ExceptionStatus;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-15 관리자 예외 목록(이상 건 확인 후 닫기). 요금 항목 없음은 요금을 확정해야 닫힌다. */
@Service
@RequiredArgsConstructor
public class CloseAnomaly {

    private final ExceptionAccess access;
    private final AnomalyRepository anomalies;
    private final DatabaseTime databaseTime;

    @Transactional
    public CloseAnomalyResult execute(CloseAnomalyCommand command) {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        access.check(command.isCentralMaster(), now);
        AnomalyState anomaly = anomalies
                .find(command.getAnomalyId())
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_ANOMALY_NOT_FOUND));
        if (anomaly.isClosed()) {
            throw new BusinessException(RentalErrorCode.RNT_ANOMALY_ALREADY_CLOSED);
        }
        if (anomaly.type() == AnomalyType.NO_FEE_ITEMS) {
            throw new BusinessException(RentalErrorCode.RNT_ANOMALY_NOT_CLOSABLE);
        }
        if (anomalies.closeIfOpen(command.getAnomalyId(), command.getAdminId(), command.getMemo(), now) == 0) {
            throw new BusinessException(RentalErrorCode.RNT_ANOMALY_ALREADY_CLOSED);
        }
        return new CloseAnomalyResult(command.getAnomalyId(), ExceptionStatus.CLOSED, command.getAdminId(), now);
    }
}
