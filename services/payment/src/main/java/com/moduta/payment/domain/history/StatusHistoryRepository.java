package com.moduta.payment.domain.history;

import org.springframework.data.repository.Repository;

/** 상태 변경 이력. */
public interface StatusHistoryRepository extends Repository<StatusHistory, Long> {

    StatusHistory save(StatusHistory history);
}
