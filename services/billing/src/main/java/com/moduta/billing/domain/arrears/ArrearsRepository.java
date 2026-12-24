package com.moduta.billing.domain.arrears;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 미납 */
public interface ArrearsRepository extends Repository<Arrears, String> {

    /** 회원의 전국 미납 합계(원). 지자체를 가리지 않는다. */
    @Query("SELECT COALESCE(SUM(a.amount), 0) FROM Arrears a WHERE a.userId = :userId AND a.status = UNPAID")
    long sumUnpaidAmount(String userId);
}
