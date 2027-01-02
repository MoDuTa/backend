package com.moduta.billing.domain.charge;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 받은 확정 차수. 번호를 rental이 정하므로 덮어쓸 수 있는 {@code save}는 열지 않는다. */
public interface ChargeRevisionRepository
        extends Repository<ChargeRevision, ChargeRevisionId>, ChargeRevisionRepositoryCustom {

    Optional<ChargeRevision> findById(ChargeRevisionId id);

    /** 보관한 정정은 대여마다 하나다(유일 제약). */
    @Query("SELECT r FROM ChargeRevision r WHERE r.rentalId = :rentalId AND r.result = HELD")
    Optional<ChargeRevision> findHeld(String rentalId);

    /** 미납 결제 요청에 담긴 미납의 보관한 정정을 담은 순서대로 읽는다. */
    @Query("""
            SELECT r FROM ArrearsPaymentItem i
            JOIN Arrears a ON a.arrearsId = i.arrearsId
            JOIN ChargeRevision r ON r.rentalId = a.rentalId
            WHERE i.requestId = :requestId AND r.result = HELD
            ORDER BY i.itemSeq
            """)
    List<ChargeRevision> findHeldInPayment(String requestId);
}
