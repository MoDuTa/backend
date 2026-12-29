package com.moduta.rental.central.domain.fee;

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
}
