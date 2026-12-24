package com.moduta.rental.regional.domain.rental;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여(ERD 3.4). */
@Repository
@RequiredArgsConstructor
public class RentalRepository {

    private final JdbcClient jdbc;

    /** 이용 중이거나 연체인 대여. 탈퇴로 이용자를 지운 대여는 알릴 곳이 없어 뺀다. */
    public List<OpenRental> findOpen() {
        return jdbc.sql("""
                SELECT rental_id, user_id FROM rental
                WHERE status IN ('RIDING', 'OVERDUE') AND user_id IS NOT NULL
                ORDER BY rental_id
                """)
                .query((rs, row) -> new OpenRental(rs.getString("rental_id"), rs.getString("user_id")))
                .list();
    }
}
