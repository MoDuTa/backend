package com.moduta.report.domain.closure;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** F-RPT-07 장기 미회수 변경 이력 저장소. */
public interface UnrecoveredChangeRepository
        extends JpaRepository<UnrecoveredChange, UnrecoveredChangeId>, UnrecoveredChangeRepositoryCustom {

    Optional<UnrecoveredChange> findTopByIdBikeNoOrderByIdChangeSeqDesc(String bikeNo);
}
