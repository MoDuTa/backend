package com.moduta.report.domain.closure;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** F-RPT-02·07 회수 종결 사건 저장소. */
public interface ClosureEventRepository extends JpaRepository<ClosureEvent, Long>, ClosureEventRepositoryCustom {

    List<ClosureEvent> findByBikeNoAndBasisAtGreaterThanEqualOrderByBasisAtAsc(String bikeNo, Instant basisAt);
}
