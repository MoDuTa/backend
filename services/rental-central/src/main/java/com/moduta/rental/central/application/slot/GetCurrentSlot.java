package com.moduta.rental.central.application.slot;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.slot.SlotOccupant;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import java.util.Objects;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 7 진행 중 대여 위치)
 *
 * <p>DB에 연결하지 못한 것을 503으로 바꾸려고 트랜잭션을 직접 연다. 앱은 기기에 남은 지자체와 번호를 쓴다(F-RNT-10 E2).
 */
@Slf4j
@Service
public class GetCurrentSlot {

    private final UserSlotRepository slots;
    private final TransactionTemplate readOnly;

    public GetCurrentSlot(UserSlotRepository slots, PlatformTransactionManager transactions) {
        this.slots = slots;
        this.readOnly = new TransactionTemplate(transactions);
        readOnly.setReadOnly(true);
    }

    public Optional<SlotOccupant> execute(String userId) {
        try {
            return Objects.requireNonNull(readOnly.execute(status -> slots.findOccupant(userId)));
        } catch (TransientDataAccessException | DataAccessResourceFailureException | TransactionException e) {
            log.warn("진행 중 대여 위치를 읽지 못했습니다", e);
            throw new BusinessException(RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE);
        }
    }
}
