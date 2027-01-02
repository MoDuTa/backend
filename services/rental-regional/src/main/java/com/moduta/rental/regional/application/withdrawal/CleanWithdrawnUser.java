package com.moduta.rental.regional.application.withdrawal;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.domain.withdrawal.WithdrawalRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-27 탈퇴 잠금(탈퇴 확정 반영 2단계). 이 지역의 자료에서 탈퇴한 회원의 번호를 지운다. 자전거 상태와 확정 요금은 바꾸지 않는다. */
@Service
@RequiredArgsConstructor
public class CleanWithdrawnUser {

    private final WithdrawalRepository withdrawals;
    private final DatabaseTime databaseTime;

    @Transactional
    public void execute(String userId, String withdrawalRequestId, OffsetDateTime confirmedAt) {
        withdrawals.lockUser(userId);
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        if (withdrawals.insertIfAbsent(userId, withdrawalRequestId, confirmedAt, now) == 1) {
            withdrawals.unlink(userId);
        }
    }
}
