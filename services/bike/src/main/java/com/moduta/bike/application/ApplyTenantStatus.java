package com.moduta.bike.application;

import static com.moduta.common.tenant.TenantStatus.ENDED;
import static com.moduta.common.tenant.TenantStatusChange.Type.APPLY;

import com.moduta.bike.domain.copy.TenantBikeRepository;
import com.moduta.bike.domain.copy.TenantBikeRepository.State;
import com.moduta.bike.domain.copy.TenantUpdate;
import java.time.Clock;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIK-10 실제 적용과 예약을 각각 비교하고 종료 확정 때 신규 등록을 차단한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplyTenantStatus {
    private final TenantBikeRepository repository;
    private final Clock clock;

    @Transactional
    public void execute(TenantUpdate update) {
        repository.lockForUpdate();
        if (repository.blocked()) return;
        var stored = repository.state();
        State prior = stored.orElseGet(State::empty);
        var old = prior.copy();
        var current = old.current();
        var change = update.change();
        long applied = current == null ? 0 : current.appliedNo();
        var result = old.apply(change);
        boolean reservationConflict =
                change.changeNo() == old.latestChangeNo() && !Objects.equals(old.reservation(), change.reservation());
        if (!result.isChanged() && !update.fromSource() && !reservationConflict) return;

        if (change.isNewerThan(old.latestChangeNo())
                && update.closedReservationNo() != null
                && (old.reservation() == null
                        || update.closedReservationNo() != old.reservation().reservationNo())) {
            log.info("지자체 통지의 닫힌 예약 번호가 현재 사본과 다릅니다.");
        }
        boolean needsCheck = current == null || prior.recheck();
        if (update.fromSource()) {
            needsCheck = change.applied().appliedNo() < applied || change.changeNo() < old.latestChangeNo();
            if (current != null
                    && change.applied().appliedNo() == applied
                    && !change.applied().equals(current)) {
                needsCheck = true;
            }
        } else if (change.type() == APPLY && result.isApplied()) {
            needsCheck = prior.recheck() || !Objects.equals(update.previousAppliedNo(), applied);
        } else if (change.type() != APPLY && change.applied().appliedNo() != applied) {
            needsCheck = true;
        }

        // 같은 변경 번호에 모순이 있으면 기존 예약은 보존하고, 새 적용 번호만 독립적으로 반영한다.
        var next = new State(result.copy(), needsCheck || reservationConflict);
        if (!next.equals(prior) || stored.isEmpty()) repository.save(next);
        if (result.isApplied() && change.applied().status() == ENDED && update.endedAt() != null) {
            repository.blockAndCloseWaitingRepairs(change.applied().appliedNo(), update.endedAt(), clock.instant());
        }
    }
}
