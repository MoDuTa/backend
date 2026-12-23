package com.moduta.simulator.domain.pg;

import java.util.Optional;
import org.springframework.data.repository.Repository;

/** 모의 거래(승인). 번호를 payment가 정해 {@code save}는 처음 결과를 덮어쓸 수 있으므로 열지 않는다. */
public interface MockPaymentRepository extends Repository<MockPayment, String>, MockPaymentRepositoryCustom {

    Optional<MockPayment> findById(String paymentId);
}
