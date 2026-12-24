package com.moduta.rental.regional.domain.templock;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 임시잠금 해제 요청(ERD 3.8). */
@Repository
@RequiredArgsConstructor
public class TempUnlockRequestRepository {

    private final JdbcClient jdbc;

    /** 그 대여의 임시잠금 해제 요청인지 */
    public boolean existsForRental(String unlockRequestId, String rentalId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM temp_unlock_request
                               WHERE unlock_request_id = :unlockRequestId AND rental_id = :rentalId)
                """)
                .param("unlockRequestId", unlockRequestId)
                .param("rentalId", rentalId)
                .query(Boolean.class)
                .single();
    }
}
