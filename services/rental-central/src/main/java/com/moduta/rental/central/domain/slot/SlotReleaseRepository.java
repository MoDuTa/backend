package com.moduta.rental.central.domain.slot;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 해제한 대여 요청 번호와 해제 이력(ERD 3.37). */
@Repository
@RequiredArgsConstructor
public class SlotReleaseRepository {

    private final JdbcClient jdbc;

    /** 이미 해제한 대여 요청 번호인지 */
    public boolean exists(String rentRequestId) {
        return existsNotEarlier(rentRequestId, 0);
    }

    /** 이 번호의 그 차수나 뒤 차수의 해제를 이미 받았는지(D-RNT-211) */
    public boolean existsNotEarlier(String rentRequestId, int slotSeq) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM slot_release
                               WHERE rent_request_id = :rentRequestId AND slot_seq >= :slotSeq)
                """)
                .param("rentRequestId", rentRequestId)
                .param("slotSeq", slotSeq)
                .query(Boolean.class)
                .single();
    }

    /**
     * 해제를 기록한다. 같은 번호와 차수의 해제를 이미 받았으면 0이다.
     *
     * @param wasOccupied 그 번호가 자리에 있었는지
     * @param releasedAt 해제를 처리한 시각
     */
    public int insertIfAbsent(SlotRelease release, boolean wasOccupied, OffsetDateTime releasedAt) {
        return jdbc.sql("""
                INSERT INTO slot_release
                    (rent_request_id, slot_seq, user_id, tenant_id, release_reason, fee_revision, fee_amount,
                     was_occupied, released_at)
                VALUES (:rentRequestId, :slotSeq, :userId, :tenantId, :releaseReason, :feeRevision, :feeAmount,
                        :wasOccupied, :releasedAt)
                ON CONFLICT (rent_request_id, slot_seq) DO NOTHING
                """)
                .param("rentRequestId", release.getRentRequestId())
                .param("slotSeq", release.getSlotSeq())
                .param("userId", release.getUserId())
                .param("tenantId", release.getTenantId())
                .param("releaseReason", release.getReleaseReason().name())
                .param("feeRevision", release.getFeeRevision())
                .param("feeAmount", release.getFeeAmount())
                .param("wasOccupied", wasOccupied)
                .param("releasedAt", releasedAt)
                .update();
    }

    /** 탈퇴가 확정된 회원의 이력을 지운다. 회원 번호와 대여 번호가 함께 있어 남기면 끊은 연결을 다시 이을 수 있다(D-RNT-206). */
    public int deleteByUser(String userId) {
        return jdbc.sql("DELETE FROM slot_release WHERE user_id = :userId")
                .param("userId", userId)
                .update();
    }
}
