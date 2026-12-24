package com.moduta.rental.regional.domain.rent;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여 요청(ERD 3.2). 대여 번호는 그 대여를 만든 대여 요청 번호와 같다. */
@Repository
@RequiredArgsConstructor
public class RentRequestRepository {

    private final JdbcClient jdbc;

    /** 이 자전거로 한 대여 요청인지 */
    public boolean existsOnBike(String rentRequestId, String bikeNo) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM rent_request WHERE rent_request_id = :rentRequestId AND bike_no = :bikeNo)
                """)
                .param("rentRequestId", rentRequestId)
                .param("bikeNo", bikeNo)
                .query(Boolean.class)
                .single();
    }
}
