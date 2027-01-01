package com.moduta.prediction.application.query;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.prediction.domain.PredictionErrorCode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.NonTransientDataAccessResourceException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 조회 하나에 쓰는 값을 모두 같은 시점으로 읽는다. 예측 갱신은 결과와 호출 기록을 한 트랜잭션에서 바꾸므로, 나눠 읽으면 앞 회차와 새 회차가 섞인다.
 *
 * <p>DB에 연결하지 못했거나 제한 시간 안에 읽지 못한 것을 503으로 바꾸려고 트랜잭션을 직접 연다.
 */
@Slf4j
@Component
class SnapshotReader {

    /** field-ops의 제한 시간 3초(API-PRD-07) 안에 답하려고 둔다. DB 연결을 얻은 뒤부터 잰다 */
    private static final int TIMEOUT_SECONDS = 2;

    private final DatabaseTime databaseTime;
    private final PlatformTransactionManager transactions;

    SnapshotReader(DatabaseTime databaseTime, PlatformTransactionManager transactions) {
        this.databaseTime = databaseTime;
        this.transactions = transactions;
    }

    /**
     * 현재 시각도 트랜잭션 안에서 읽는다. 밖에서 먼저 읽으면 그사이 저장된 새 계획이 아직 시작하지 않은 것으로 보여 유효한 계획이 없다고 답한다.
     *
     * @param query 현재 시각을 받아 읽는 일
     */
    <T> T read(Function<OffsetDateTime, T> query) {
        return read(TIMEOUT_SECONDS, query);
    }

    /** 읽을 양이 많은 집계처럼 제한 시간을 따로 두는 조회 */
    <T> T read(int timeoutSeconds, Function<OffsetDateTime, T> query) {
        TransactionTemplate snapshot = new TransactionTemplate(transactions);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setTimeout(timeoutSeconds);
        try {
            return Objects.requireNonNull(
                    snapshot.execute(status -> query.apply(databaseTime.now().atOffset(ZoneOffset.UTC))));
        } catch (TransientDataAccessException | NonTransientDataAccessResourceException | TransactionException e) {
            log.warn("예측 자료를 읽지 못했습니다", e);
            throw new BusinessException(PredictionErrorCode.PRD_SERVICE_UNAVAILABLE);
        }
    }
}
