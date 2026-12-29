package com.moduta.prediction.application.copy;

import com.moduta.common.tenant.TenantStatusChange;
import com.moduta.common.tenant.TenantStatusCopy;
import com.moduta.prediction.domain.copy.TenantSnapshotRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PRD-04 예측 대상 사본 반영(2단계, 지자체 상태). 이벤트와 하루 한 번 대조가 함께 쓴다. */
@Service
@RequiredArgsConstructor
public class ApplyTenantStatus {

    private final TenantSnapshotRepository snapshots;

    /**
     * 예정과 현재 상태를 따로 비교해 앞선 번호만 반영한다(E2).
     *
     * @return 사본을 바꿨는지
     */
    @Transactional
    public boolean execute(TenantStatusChange<Boolean> change) {
        snapshots.lock();
        TenantStatusCopy.Result<Boolean> result = apply(change);
        if (result.isChanged()) {
            snapshots.save(result.copy());
        }
        return result.isChanged();
    }

    private TenantStatusCopy.Result<Boolean> apply(TenantStatusChange<Boolean> change) {
        Optional<TenantStatusCopy<Boolean>> saved = snapshots.find();
        if (saved.isPresent()) {
            return saved.get().apply(change);
        }
        // 어느 변경에나 지금의 현재 상태가 담겨 온다. 첫 행은 적용 확정이 아니어도 그 값으로 만든다(ERD 3.2)
        return TenantStatusCopy.<Boolean>empty()
                .apply(new TenantStatusChange<>(
                        TenantStatusChange.Type.APPLY, change.changeNo(), change.applied(), change.reservation()));
    }
}
