package com.moduta.rental.central.domain.slot;

import com.moduta.rental.central.domain.fee.PendingFee;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 이용자 선점 자리(ERD 3.36). 회원마다 한 행이라 그 회원의 자리, 탈퇴 잠금, 이용 내역 연결을 바꾸는 일의 차례를 세운다. */
@Repository
@RequiredArgsConstructor
public class UserSlotRepository {

    private final JdbcClient jdbc;

    /** 회원의 자리를 잠그고 읽는다. 한 번도 쓰지 않은 회원이면 빈 자리를 넣는다. */
    public UserSlot lock(String userId) {
        jdbc.sql("INSERT INTO user_slot (user_id) VALUES (:userId) ON CONFLICT (user_id) DO NOTHING")
                .param("userId", userId)
                .update();
        return jdbc.sql("""
                SELECT slot_status, tenant_id, rent_request_id, occupied_at FROM user_slot
                WHERE user_id = :userId
                FOR UPDATE
                """)
                .param("userId", userId)
                .query((rs, row) -> toSlot(rs))
                .single();
    }

    /**
     * 여러 회원의 탈퇴 확정과 차례를 세운다. 자리는 읽거나 바꾸지 않아 키만 잠근다(ERD 3.40).
     *
     * <p>두 묶음에 같은 회원이 섞여 있어도 서로 기다리지 않게 회원 번호 순서로 잠근다.
     */
    public void lockKeys(Collection<String> userIds) {
        String[] ids = userIds.toArray(String[]::new);
        jdbc.sql("""
                INSERT INTO user_slot (user_id)
                SELECT user_id FROM unnest(CAST(:userIds AS varchar[])) AS u(user_id) ORDER BY user_id
                ON CONFLICT (user_id) DO NOTHING
                """).param("userIds", ids).update();
        jdbc.sql("""
                SELECT user_id FROM user_slot WHERE user_id = ANY(CAST(:userIds AS varchar[]))
                ORDER BY user_id
                FOR KEY SHARE
                """).param("userIds", ids).query(String.class).list();
    }

    /** 자리를 차지한 대여 요청이나 대여 */
    public Optional<SlotOccupant> findOccupant(String userId) {
        return jdbc.sql("""
                SELECT slot_status, tenant_id, rent_request_id, occupied_at FROM user_slot
                WHERE user_id = :userId AND slot_status = 'OCCUPIED'
                """)
                .param("userId", userId)
                .query((rs, row) -> toSlot(rs))
                .optional()
                .map(UserSlot::occupant);
    }

    /**
     * 자리와 막는 요금을 함께 읽는다. 막는 요금이 여러 건이면 가장 먼저 건 것이다(D-RNT-220).
     *
     * <p>한 문장으로 읽는다. 나눠 읽으면 그 사이에 커밋된 해제 때문에 자리도 요금도 없는 것으로 보일 수 있다(D-RNT-125).
     */
    public SlotAvailability getAvailability(String userId) {
        return jdbc.sql("""
                SELECT coalesce(s.slot_status, 'EMPTY') AS slot_status, s.tenant_id, s.rent_request_id, s.occupied_at,
                       f.tenant_id AS fee_tenant_id, f.rental_id AS fee_rental_id
                FROM (SELECT 1) AS one
                LEFT JOIN user_slot s ON s.user_id = :userId
                LEFT JOIN LATERAL (SELECT tenant_id, rental_id FROM rental_fee_state
                                   WHERE user_id = :userId AND is_blocking
                                   ORDER BY registered_at, rental_id
                                   LIMIT 1) f ON true
                """)
                .param("userId", userId)
                .query((rs, row) -> {
                    UserSlot slot = toSlot(rs);
                    @Nullable String rentalId = rs.getString("fee_rental_id");
                    return new SlotAvailability(
                            slot.status(),
                            slot.occupant(),
                            rentalId == null ? null : new PendingFee(rs.getString("fee_tenant_id"), rentalId));
                })
                .single();
    }

    /** 빈 자리를 대여 요청으로 채운다. 첫 자리 잡기라 자리 차수는 0이다. */
    public int occupyIfEmpty(String userId, SlotOccupant occupant) {
        return jdbc.sql("""
                UPDATE user_slot
                SET slot_status = 'OCCUPIED', tenant_id = :tenantId, rent_request_id = :rentRequestId,
                    occupied_at = :occupiedAt
                WHERE user_id = :userId AND slot_status = 'EMPTY'
                """)
                .param("userId", userId)
                .param("tenantId", occupant.tenantId())
                .param("rentRequestId", occupant.rentRequestId())
                .param("occupiedAt", occupant.occupiedAt())
                .update();
    }

    /** 빈 자리를 이 차수로 채운다. 이미 그 번호의 자리면 들어온 시각은 두고 더 큰 차수로만 바꾼다. */
    public int reoccupyIfEmptyOrHeld(String userId, SlotOccupant occupant, int slotSeq) {
        return jdbc.sql("""
                UPDATE user_slot
                SET slot_status = 'OCCUPIED', tenant_id = :tenantId, rent_request_id = :rentRequestId,
                    occupied_at = coalesce(occupied_at, :occupiedAt), slot_seq = GREATEST(slot_seq, :slotSeq)
                WHERE user_id = :userId AND (slot_status = 'EMPTY' OR rent_request_id = :rentRequestId)
                """)
                .param("userId", userId)
                .param("tenantId", occupant.tenantId())
                .param("rentRequestId", occupant.rentRequestId())
                .param("occupiedAt", occupant.occupiedAt())
                .param("slotSeq", slotSeq)
                .update();
    }

    /** 이 차수까지 잡은 자리만 비운다. 더 뒤 차수로 다시 잡았으면 0이다(D-RNT-211). */
    public int releaseIfHeldUpTo(String userId, String rentRequestId, int slotSeq) {
        return jdbc.sql("""
                UPDATE user_slot
                SET slot_status = 'EMPTY', tenant_id = NULL, rent_request_id = NULL, occupied_at = NULL, slot_seq = 0
                WHERE user_id = :userId AND rent_request_id = :rentRequestId AND slot_seq <= :slotSeq
                """)
                .param("userId", userId)
                .param("rentRequestId", rentRequestId)
                .param("slotSeq", slotSeq)
                .update();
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

    private static UserSlot toSlot(ResultSet rs) throws SQLException {
        SlotStatus status = SlotStatus.valueOf(rs.getString("slot_status"));
        return new UserSlot(
                status,
                status == SlotStatus.OCCUPIED
                        ? new SlotOccupant(
                                rs.getString("tenant_id"),
                                rs.getString("rent_request_id"),
                                rs.getObject("occupied_at", OffsetDateTime.class))
                        : null);
    }
}
