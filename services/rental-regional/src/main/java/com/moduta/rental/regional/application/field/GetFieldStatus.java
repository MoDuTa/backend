package com.moduta.rental.regional.application.field;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.field.dto.GetFieldStatusResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.field.FieldStatusRepository;
import java.time.ZoneOffset;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-31 현장 현황 조회. 세 목록을 같은 시점의 값으로 읽는다.
 *
 * <p>제한 시간 안에 읽지 못한 것을 503으로 바꾸려고 트랜잭션을 직접 연다. field-ops는 이번 회차를 건너뛴다(E1).
 */
@Slf4j
@Service
public class GetFieldStatus {

    /** 부르는 쪽의 제한 시간 3초(API 명세서 1.2) 안에 답하려고 둔다. DB 연결을 얻은 뒤부터 잰다 */
    private static final int TIMEOUT_SECONDS = 2;

    private final FieldStatusRepository fieldStatus;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate snapshot;

    public GetFieldStatus(
            FieldStatusRepository fieldStatus, DatabaseTime databaseTime, PlatformTransactionManager transactions) {
        this.fieldStatus = fieldStatus;
        this.databaseTime = databaseTime;
        this.snapshot = new TransactionTemplate(transactions);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setTimeout(TIMEOUT_SECONDS);
    }

    public GetFieldStatusResult execute() {
        try {
            return Objects.requireNonNull(snapshot.execute(status -> read()));
        } catch (TransientDataAccessException | TransactionException e) {
            log.warn("현장 현황을 제한 시간 안에 읽지 못했습니다", e);
            throw new BusinessException(RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE);
        }
    }

    private GetFieldStatusResult read() {
        return new GetFieldStatusResult(
                databaseTime.now().atOffset(ZoneOffset.UTC),
                fieldStatus.findAvailabilities(),
                fieldStatus.findStationTargets(),
                fieldStatus.findOutsideTargets());
    }
}
