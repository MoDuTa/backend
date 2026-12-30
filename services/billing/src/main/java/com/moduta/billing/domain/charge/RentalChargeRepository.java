package com.moduta.billing.domain.charge;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 요금 확정 결과. 회원 행을 잡은 뒤에만 바꾼다. */
public interface RentalChargeRepository extends Repository<RentalCharge, String>, RentalChargeRepositoryCustom {

    Optional<RentalCharge> findById(String rentalId);

    /** 회원 행을 잡으려고 주인만 먼저 읽는다. 저장한 뒤 바뀌지 않는다. */
    @Query("SELECT c.userId FROM RentalCharge c WHERE c.rentalId = :rentalId")
    Optional<String> findUserId(String rentalId);

    /** 그 회원의 대여만 찾는다. */
    @Query("""
            SELECT new com.moduta.billing.domain.charge.ChargedRental(c, a)
            FROM RentalCharge c LEFT JOIN Arrears a ON a.rentalId = c.rentalId
            WHERE c.rentalId IN :rentalIds AND c.userId = :userId
            """)
    List<ChargedRental> findOfUser(String userId, Collection<String> rentalIds);

    /** 그 지자체의 대여만 찾는다. */
    @Query("""
            SELECT new com.moduta.billing.domain.charge.ChargedRental(c, a)
            FROM RentalCharge c LEFT JOIN Arrears a ON a.rentalId = c.rentalId
            WHERE c.rentalId IN :rentalIds AND c.tenantId = :tenantId
            """)
    List<ChargedRental> findOfTenant(String tenantId, Collection<String> rentalIds);
}
