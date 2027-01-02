package com.moduta.rental.central.domain.fee;

import java.time.OffsetDateTime;
import java.util.Optional;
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

    /** 새 대여를 막는 요금. 여러 건이면 가장 먼저 건 것이다(D-RNT-220). */
    public Optional<PendingFee> findOldestBlocking(String userId) {
        return jdbc.sql("""
                SELECT tenant_id, rental_id FROM rental_fee_state
                WHERE user_id = :userId AND is_blocking
                ORDER BY registered_at, rental_id
                LIMIT 1
                """)
                .param("userId", userId)
                .query((rs, row) -> new PendingFee(rs.getString("tenant_id"), rs.getString("rental_id")))
                .optional();
    }

    /** 이 대여의 요금이 이용자의 새 대여를 막고 있는지 */
    public boolean isBlocking(String userId, String rentalId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM rental_fee_state
                               WHERE rental_id = :rentalId AND user_id = :userId AND is_blocking)
                """)
                .param("userId", userId)
                .param("rentalId", rentalId)
                .query(Boolean.class)
                .single();
    }

    /**
     * 첫 확정 요금을 등록하고, 0원보다 크면 새 대여를 막는다. 이미 등록했으면 0이다.
     *
     * <p>반영 완료가 먼저 와 있으면 요금만 적고 막지 않는다(F-RNT-33 E5).
     */
    public int registerFirstIfAbsent(FirstFee fee, OffsetDateTime registeredAt) {
        boolean isBlocking = fee.amount() > 0;
        return jdbc.sql("""
                INSERT INTO rental_fee_state AS saved
                    (rental_id, tenant_id, user_id, first_amount, is_blocking, registered_at)
                VALUES (:rentalId, :tenantId, :userId, :amount, :isBlocking, :registeredAt)
                ON CONFLICT (rental_id) DO UPDATE
                SET user_id = EXCLUDED.user_id, first_amount = EXCLUDED.first_amount,
                    is_blocking = EXCLUDED.is_blocking AND saved.applied_revision IS NULL,
                    registered_at = CASE WHEN saved.applied_revision IS NULL THEN EXCLUDED.registered_at END
                WHERE saved.first_amount IS NULL
                """)
                .param("rentalId", fee.rentalId())
                .param("tenantId", fee.tenantId())
                .param("userId", fee.userId())
                .param("amount", fee.amount())
                .param("isBlocking", isBlocking)
                .param("registeredAt", isBlocking ? registeredAt : null)
                .update();
    }

    /** billing이 반영한 차수를 적고 막기를 푼다. 모르는 대여면 차수만 적는다(F-RNT-33 E6). */
    public void saveApplied(String rentalId, String tenantId, int appliedRevision, OffsetDateTime clearedAt) {
        jdbc.sql("""
                INSERT INTO rental_fee_state AS saved (rental_id, tenant_id, applied_revision)
                VALUES (:rentalId, :tenantId, :appliedRevision)
                ON CONFLICT (rental_id) DO UPDATE
                SET applied_revision = GREATEST(saved.applied_revision, EXCLUDED.applied_revision),
                    is_blocking = false,
                    cleared_at = CASE WHEN saved.is_blocking THEN :clearedAt ELSE saved.cleared_at END
                """)
                .param("rentalId", rentalId)
                .param("tenantId", tenantId)
                .param("appliedRevision", appliedRevision)
                .param("clearedAt", clearedAt)
                .update();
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
