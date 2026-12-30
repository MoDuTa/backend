package com.moduta.rental.regional.application.daily;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.copy.TenantSnapshotRepository;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 날짜별 대조의 건수, 목록, 마감 표시를 같은 시점의 값으로 읽는다.
 *
 * <p>제한 시간 안에 읽지 못한 것을 503으로 바꾸려고 트랜잭션을 직접 연다. 부르는 쪽은 다음 날 다시 묻는다(E1).
 */
@Slf4j
@Component
class DailySnapshotReader {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    /** 부르는 쪽의 제한 시간 3초(API 명세서 1.2) 안에 답하려고 둔다. DB 연결을 얻은 뒤부터 잰다 */
    private static final int TIMEOUT_SECONDS = 2;

    private final TenantSnapshotRepository tenants;
    private final TransactionTemplate snapshot;

    DailySnapshotReader(TenantSnapshotRepository tenants, PlatformTransactionManager transactions) {
        this.tenants = tenants;
        this.snapshot = new TransactionTemplate(transactions);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setTimeout(TIMEOUT_SECONDS);
    }

    <T> T read(Supplier<T> query) {
        try {
            return Objects.requireNonNull(snapshot.execute(status -> query.get()));
        } catch (TransientDataAccessException | TransactionException e) {
            log.warn("날짜별 대여를 제한 시간 안에 읽지 못했습니다", e);
            throw new BusinessException(RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE);
        }
    }

    /** 대조 마감 날짜(한국). 정리 완료 시각이 든 날짜이고 아직 마감이 아니면 null이다(D-RNT-144). */
    @Nullable
    LocalDate reconClosedDate() {
        return tenants.findCleanupCompletedAt()
                .map(completedAt -> completedAt.atZoneSameInstant(KOREA).toLocalDate())
                .orElse(null);
    }
}
