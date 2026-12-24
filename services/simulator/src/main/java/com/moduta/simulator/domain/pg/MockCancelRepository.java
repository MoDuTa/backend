package com.moduta.simulator.domain.pg;

import java.util.List;
import java.util.Optional;
import org.springframework.data.repository.Repository;

/** 모의 거래(취소). 번호를 payment가 정해 {@code save}는 처음 결과를 덮어쓸 수 있으므로 열지 않는다. */
public interface MockCancelRepository extends Repository<MockCancel, String>, MockCancelRepositoryCustom {

    Optional<MockCancel> findById(String refundId);

    /** 결제 하나의 취소 기록. 처리한 순서다. */
    List<MockCancel> findByPaymentIdOrderByProcessedAtAscRefundIdAsc(String paymentId);
}
