package com.moduta.station.domain.station;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** F-STN-02 대여소 변경 대상 잠금. */
public interface StationRepository extends JpaRepository<Station, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Station s where s.stationId=:id")
    Optional<Station> lock(@Param("id") String id);
}
