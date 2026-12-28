package com.moduta.rental.regional.domain.rent;

import com.moduta.rental.regional.domain.device.DeviceKey;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여 요청(ERD 3.2). 대여 번호는 그 대여를 만든 대여 요청 번호와 같다. */
@Repository
@RequiredArgsConstructor
public class RentRequestRepository {

    private final JdbcClient jdbc;

    /**
     * 이 자전거로 했거나 이 단말이 승인한 대여 요청의 자전거. 둘 다 아니면 비어 있다.
     *
     * <p>단말을 다른 자전거로 옮긴 뒤 앞 자전거의 사건이 오면 두 자전거가 다르다(D-RNT-189).
     */
    public Optional<String> findBikeNo(String rentRequestId, String bikeNo, DeviceKey key) {
        return jdbc.sql("""
                SELECT bike_no FROM rent_request
                WHERE rent_request_id = :rentRequestId AND (bike_no = :bikeNo OR device_key = :key)
                """)
                .param("rentRequestId", rentRequestId)
                .param("bikeNo", bikeNo)
                .param("key", key.bytes())
                .query(String.class)
                .optional();
    }
}
