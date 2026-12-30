package com.moduta.billing.domain.charge;

import java.util.Optional;
import org.springframework.data.repository.Repository;

/** 받은 확정 차수. 번호를 rental이 정하므로 덮어쓸 수 있는 {@code save}는 열지 않는다. */
public interface ChargeRevisionRepository
        extends Repository<ChargeRevision, ChargeRevisionId>, ChargeRevisionRepositoryCustom {

    Optional<ChargeRevision> findById(ChargeRevisionId id);
}
