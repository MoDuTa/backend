package com.moduta.rental.regional.application.rent.evidence;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.rent.LateConfirmNotice;
import com.moduta.rental.regional.application.ride.AdminReturnCorrection;
import com.moduta.rental.regional.domain.rent.SlotAnswer;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 증거를 훑는 트랜잭션과 중앙 rental 호출을 번갈아 실행한다(ERD 3.11의 두 트랜잭션, D-RNT-211).
 *
 * <p>같은 대여 요청은 두 번까지만 물으므로 훑기는 끝난다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvidencePasses {

    private final CentralSlotPort slots;
    private final LateConfirmNotice lateConfirmNotice;
    private final AdminReturnCorrection adminReturns;
    private final RentalRepository rentals;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /**
     * 증거를 훑는다.
     *
     * @param body 트랜잭션 안에서 부른다. 여러 번 부를 수 있고 마지막 결과를 쓴다
     */
    public <T> T run(Function<EvidencePass, T> body) {
        Map<String, SlotReply> replies = new HashMap<>();
        Set<String> givenUp = new HashSet<>();
        while (true) {
            EvidencePass pass = new EvidencePass(() -> databaseTime.now().atOffset(ZoneOffset.UTC), replies, givenUp);
            T result = Objects.requireNonNull(transaction.execute(status -> {
                T judged = body.apply(pass);
                pass.lateLocks().forEach(lock -> adminReturns.settle(lock, pass.now()));
                notifyStillRiding(pass);
                return judged;
            }));
            if (!pass.willRunAgain()) {
                return result;
            }
            for (SlotAsk ask : pass.asks()) {
                replies.put(ask.rentRequestId(), new SlotReply(ask, call(ask)));
            }
        }
    }

    /** 함께 온 잠금으로 반납까지 끝났으면 반납 완료를 알리므로, 아직 끝나지 않은 대여만 알린다. */
    private void notifyStillRiding(EvidencePass pass) {
        pass.lateConfirmed().forEach((rental, userId) -> {
            if (rentals.isOpen(rental.rentalId())) {
                lateConfirmNotice.request(rental, userId, pass.now());
            }
        });
    }

    private @Nullable SlotAnswer call(SlotAsk ask) {
        try {
            return slots.reoccupy(ask.userId(), ask.rentRequestId(), ask.slotSeq());
        } catch (RemoteCallException | IllegalArgumentException e) {
            log.warn("이용자 자리를 다시 잡지 못해 대여 확정을 미룹니다: {}", ask.rentRequestId(), e);
            return null;
        }
    }
}
