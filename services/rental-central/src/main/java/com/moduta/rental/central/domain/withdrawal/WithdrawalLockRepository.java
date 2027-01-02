package com.moduta.rental.central.domain.withdrawal;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 탈퇴 요청별 잠금 기록(ERD 3.39). 그 회원의 자리를 잠근 채로만 바꾼다. */
@Repository
@RequiredArgsConstructor
public class WithdrawalLockRepository {

    private final JdbcClient jdbc;

    public Optional<WithdrawalLock> find(String userId, String withdrawalRequestId) {
        return jdbc.sql("""
                SELECT status, created_at FROM withdrawal_lock
                WHERE user_id = :userId AND withdrawal_request_id = :withdrawalRequestId
                """)
                .param("userId", userId)
                .param("withdrawalRequestId", withdrawalRequestId)
                .query((rs, row) -> new WithdrawalLock(
                        WithdrawalLock.Status.valueOf(rs.getString("status")),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .optional();
    }

    /** 이 접수보다 나중에 접수한 탈퇴 요청이 있는지. 탈퇴가 확정된 회원이면 언제나 참이다(D-RNT-205). */
    public boolean existsNotEarlier(String userId, OffsetDateTime acceptedAt) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM withdrawal_lock
                               WHERE user_id = :userId AND (accepted_at >= :acceptedAt OR status = 'CONFIRMED'))
                """)
                .param("userId", userId)
                .param("acceptedAt", acceptedAt)
                .query(Boolean.class)
                .single();
    }

    /** 탈퇴가 확정된 회원인지 */
    public boolean isConfirmed(String userId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM withdrawal_lock WHERE user_id = :userId AND status = 'CONFIRMED')
                """).param("userId", userId).query(Boolean.class).single();
    }

    /** 이 가운데 탈퇴가 확정된 회원 */
    public Set<String> findConfirmed(Collection<String> userIds) {
        return jdbc.sql("""
                SELECT user_id FROM withdrawal_lock
                WHERE user_id = ANY(CAST(:userIds AS varchar[])) AND status = 'CONFIRMED'
                """)
                .param("userIds", userIds.toArray(String[]::new))
                .query(String.class)
                .set();
    }

    public void insertLocked(
            String userId, String withdrawalRequestId, OffsetDateTime acceptedAt, OffsetDateTime lockedAt) {
        jdbc.sql("""
                INSERT INTO withdrawal_lock (user_id, withdrawal_request_id, status, accepted_at, created_at)
                VALUES (:userId, :withdrawalRequestId, 'LOCKED', :acceptedAt, :lockedAt)
                """)
                .param("userId", userId)
                .param("withdrawalRequestId", withdrawalRequestId)
                .param("acceptedAt", acceptedAt)
                .param("lockedAt", lockedAt)
                .update();
    }

    /** 잠금보다 먼저 온 해제를 남긴다. 그 번호의 기록이 이미 있으면 0이다. */
    public int insertReleasedIfAbsent(String userId, String withdrawalRequestId, OffsetDateTime releasedAt) {
        return jdbc.sql("""
                INSERT INTO withdrawal_lock (user_id, withdrawal_request_id, status, closed_at)
                VALUES (:userId, :withdrawalRequestId, 'RELEASED', :releasedAt)
                ON CONFLICT (user_id, withdrawal_request_id) DO NOTHING
                """)
                .param("userId", userId)
                .param("withdrawalRequestId", withdrawalRequestId)
                .param("releasedAt", releasedAt)
                .update();
    }

    /** 그 회원에게 걸려 있는 잠금을 해제로 닫는다. */
    public int releaseAllLocked(String userId, OffsetDateTime releasedAt) {
        return jdbc.sql("""
                UPDATE withdrawal_lock SET status = 'RELEASED', closed_at = :releasedAt
                WHERE user_id = :userId AND status = 'LOCKED'
                """)
                .param("userId", userId)
                .param("releasedAt", releasedAt)
                .update();
    }

    /**
     * 걸려 있는 잠금을 닫는다. 걸려 있지 않으면 0이다.
     *
     * @param status {@code RELEASED}나 {@code CONFIRMED}
     */
    public int closeIfLocked(
            String userId, String withdrawalRequestId, WithdrawalLock.Status status, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE withdrawal_lock SET status = :status, closed_at = :closedAt
                WHERE user_id = :userId AND withdrawal_request_id = :withdrawalRequestId AND status = 'LOCKED'
                """)
                .param("userId", userId)
                .param("withdrawalRequestId", withdrawalRequestId)
                .param("status", status.name())
                .param("closedAt", closedAt)
                .update();
    }
}
