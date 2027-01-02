package com.moduta.payment.domain.migration;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.repository.Repository;

/** 기존 서비스 결제. 저장한 뒤 바꾸지 않으므로 {@code save}는 열지 않는다. */
public interface MigratedPaymentRepository
        extends Repository<MigratedPayment, String>, MigratedPaymentRepositoryCustom {

    /** 반영 요청 번호는 지자체를 통틀어 하나뿐이다. 지자체가 다르면 찾은 다음에 거절한다. */
    Optional<MigratedPayment> findByReflectRequestId(String reflectRequestId);

    /** 같은 원본으로 저장한 건. 다시 참여한 지자체는 번호가 바뀌므로 지자체로 거르지 않는다(D-PAY-27). */
    Optional<MigratedPayment> findByLegacyOrgIdAndSourceSystemIdAndLegacyPaymentId(
            String legacyOrgId, String sourceSystemId, String legacyPaymentId);

    List<MigratedPayment> findByTenantIdAndReflectRequestIdIn(String tenantId, Collection<String> reflectRequestIds);

    /** 시민 본인의 것만. 여러 지자체에서 결제하므로 지자체로 거르지 않는다(R-PAY-05). */
    List<MigratedPayment> findByUserIdAndPaymentIdIn(String userId, Collection<String> paymentIds);
}
