package com.moduta.rental.regional.application.handover;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.rental.regional.domain.copy.TenantSnapshotRepository;
import com.moduta.rental.regional.domain.rental.HandoverRide;
import com.moduta.rental.regional.domain.rental.HandoverSourceRepository;
import com.moduta.rental.regional.domain.rental.SourceRide;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 철거 전에 넘길 원본과 시작 조건을 읽는다. 중앙을 부르는 동안 연결을 잡지 않게 읽을 때마다 트랜잭션을 따로 연다. */
@Component
class HandoverSourceReader {

    private final TenantSnapshotRepository tenants;
    private final HandoverSourceRepository sources;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate snapshot;

    HandoverSourceReader(
            TenantSnapshotRepository tenants,
            HandoverSourceRepository sources,
            DatabaseTime databaseTime,
            PlatformTransactionManager transactions) {
        this.tenants = tenants;
        this.sources = sources;
        this.databaseTime = databaseTime;
        this.snapshot = new TransactionTemplate(transactions);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** 종료 적용 번호. 운영 종료와 정리 완료를 사본에서 확인하지 못하면 여기서 끝낸다(D-RNT-200). */
    long requireEndAppliedNo() {
        return read(() -> {
            Optional<AppliedTenantStatus<Boolean>> ended = tenants.find()
                    .flatMap(tenant -> Optional.ofNullable(tenant.copy().current()))
                    .filter(current -> current.status() == TenantStatus.ENDED);
            if (ended.isEmpty()) {
                throw new IllegalStateException("지자체 상태 사본이 운영 종료가 아니어서 시작하지 않았습니다");
            }
            if (tenants.findCleanupCompletedAt().isEmpty()) {
                throw new IllegalStateException("정리 완료 시각을 아직 받지 않아 시작하지 않았습니다. 하루 한 번 하는 지자체 상태 대조가 끝난 뒤 다시 실행하세요");
            }
            return ended.get().appliedNo();
        });
    }

    /** 모든 대여의 번호와 차수를 한 시점의 값으로 읽는다. 끝나지 않은 대여가 있으면 여기서 끝낸다(D-RNT-229). */
    Source readAll() {
        return read(() -> {
            // 읽기 전의 시각이어야 한다. 중앙은 이 시각이 무효로 한 시각보다 뒤인지 본다(D-RNT-210)
            OffsetDateTime baseAt =
                    databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
            int openCount = sources.countOpen();
            if (openCount > 0) {
                throw new IllegalStateException(
                        "끝나지 않은 대여가 %d건 있어 넘기지 않았습니다. 넘기지 못한 대여는 철거와 함께 사라집니다".formatted(openCount));
            }
            return new Source(baseAt, sources.findAll());
        });
    }

    List<String> readStationIds() {
        return read(sources::findStationIds);
    }

    /** 요금 차수와 차수별 요금이 어긋나지 않게 한 시점의 값으로 읽는다. */
    List<HandoverRide> readDetails(Collection<String> rideIds) {
        return read(() -> sources.findDetails(rideIds));
    }

    private <T> T read(Supplier<T> query) {
        return Objects.requireNonNull(snapshot.execute(status -> query.get()));
    }

    /**
     * 한 번 읽은 원본
     *
     * @param baseAt 읽기 직전의 시각
     */
    record Source(OffsetDateTime baseAt, List<SourceRide> rides) {

        List<String> rideIds() {
            return rides.stream().map(SourceRide::rideId).toList();
        }
    }
}
