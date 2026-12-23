package com.moduta.common.tenant;

import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * 서비스가 가진 지자체 상태 사본. 예정 전체를 두는 서비스가 쓴다. policy와 account는 번호 비교({@link TenantStatusChange})만 쓴다.
 *
 * <p>적용 이력이 필요한 서비스(statistics, mileage, field-ops)는 빠진 적용을 여기서 알 수 없다. 자기가 이어서 확인한 적용 번호와 직전 적용 번호를 비교해
 * API-TNT-31로 채운다. 하루 한 번 대조로 현재 상태만 맞춰도 이력은 비어 있을 수 있기 때문이다.
 *
 * <p>같은 지자체의 변경이 두 pod에 함께 올 수 있으므로 사본 행을 잠그고 읽은 뒤 저장한다.
 *
 * @param latestChangeNo 예정까지 포함한 최신 변경 번호. 받은 적이 없으면 0
 * @param current 현재 상태. 적용 확정을 받은 적이 없으면 null
 * @param reservation 남은 예정
 */
public record TenantStatusCopy<F>(
        long latestChangeNo,
        @Nullable AppliedTenantStatus<F> current,
        @Nullable TenantReservation<F> reservation) {

    public static <F> TenantStatusCopy<F> empty() {
        return new TenantStatusCopy<>(0, null, null);
    }

    /** 예정과 현재 상태를 따로 비교해 반영한다. 둘 다 오래된 것이면 그대로다. */
    public Result<F> apply(TenantStatusChange<F> change) {
        long currentAppliedNo = current == null ? 0 : current.appliedNo();
        boolean isApplied = change.isAppliedAfter(currentAppliedNo);
        boolean isNewer = change.isNewerThan(latestChangeNo);
        return new Result<>(
                new TenantStatusCopy<>(
                        Math.max(latestChangeNo, change.changeNo()),
                        isApplied ? change.applied() : current,
                        isNewer ? change.reservation() : reservation),
                isApplied || isNewer,
                isApplied);
    }

    /** 적용 시각이 지났는데 아직 확정을 받지 못한 예정 */
    public Optional<TenantReservation<F>> dueReservation(Instant now) {
        return Optional.ofNullable(reservation).filter(target -> target.isDue(now));
    }

    /**
     * 반영한 결과.
     *
     * @param copy 저장할 사본
     * @param isChanged 저장할 것이 있는지
     * @param isApplied 현재 상태가 바뀌었는지. 알림·적립 제외·세션 종료 같은 후속 처리는 이때만 한다
     */
    public record Result<F>(TenantStatusCopy<F> copy, boolean isChanged, boolean isApplied) {}
}
