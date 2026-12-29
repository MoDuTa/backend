package com.moduta.rental.central.domain.fee;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여별 반영 대기 요금(ERD 3.38). */
@Repository
@RequiredArgsConstructor
public class RentalFeeStateRepository {

    private final JdbcClient jdbc;

    /** 새 대여와 탈퇴를 막는 요금이 남아 있는지 */
    public boolean existsBlocking(String userId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM rental_fee_state WHERE user_id = :userId AND is_blocking)")
                .param("userId", userId)
                .query(Boolean.class)
                .single();
    }

    /** 탈퇴가 확정된 회원의 요금 기록에서 회원 번호를 지운다. 막을 회원이 없으므로 막고 있던 요금도 푼다(D-RNT-206). */
    public int unlink(String userId, OffsetDateTime unlinkedAt) {
        return jdbc.sql("""
                UPDATE rental_fee_state
                SET user_id = NULL, is_blocking = false,
                    cleared_at = CASE WHEN is_blocking THEN :unlinkedAt ELSE cleared_at END
                WHERE user_id = :userId
                """)
                .param("userId", userId)
                .param("unlinkedAt", unlinkedAt)
                .update();
    }
}
