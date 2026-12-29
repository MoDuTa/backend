package com.moduta.rental.central.domain.slot;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 이용자 선점 자리(ERD 3.36). 회원마다 한 행이라 그 회원의 자리, 탈퇴 잠금, 이용 내역 연결을 바꾸는 일의 차례를 세운다. */
@Repository
@RequiredArgsConstructor
public class UserSlotRepository {

    private final JdbcClient jdbc;

    /** 회원의 자리를 잠그고 상태를 읽는다. 한 번도 쓰지 않은 회원이면 빈 자리를 넣는다. */
    public SlotStatus lock(String userId) {
        jdbc.sql("INSERT INTO user_slot (user_id) VALUES (:userId) ON CONFLICT (user_id) DO NOTHING")
                .param("userId", userId)
                .update();
        return jdbc.sql("SELECT slot_status FROM user_slot WHERE user_id = :userId FOR UPDATE")
                .param("userId", userId)
                .query(SlotStatus.class)
                .single();
    }

    /** 자리를 탈퇴 잠금으로 바꾼다. 앞 탈퇴 요청의 잠금이면 새 요청의 것으로 바꾼다. 대여가 차지했으면 0이다. */
    public int lockForWithdrawalIfNotOccupied(String userId, String withdrawalRequestId, OffsetDateTime acceptedAt) {
        return jdbc.sql("""
                UPDATE user_slot
                SET slot_status = 'WITHDRAW_LOCKED', withdrawal_request_id = :withdrawalRequestId,
                    withdrawal_accepted_at = :acceptedAt
                WHERE user_id = :userId AND slot_status <> 'OCCUPIED'
                """)
                .param("userId", userId)
                .param("withdrawalRequestId", withdrawalRequestId)
                .param("acceptedAt", acceptedAt)
                .update();
    }

    /** 그 탈퇴 요청이 잠근 자리만 비운다. */
    public int releaseIfLockedBy(String userId, String withdrawalRequestId) {
        return jdbc.sql("""
                UPDATE user_slot
                SET slot_status = 'EMPTY', withdrawal_request_id = NULL, withdrawal_accepted_at = NULL
                WHERE user_id = :userId AND slot_status = 'WITHDRAW_LOCKED'
                  AND withdrawal_request_id = :withdrawalRequestId
                """)
                .param("userId", userId)
                .param("withdrawalRequestId", withdrawalRequestId)
                .update();
    }
}
