package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.BIK_NOT_FOUND;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.BikeReadRepository;
import com.moduta.bike.domain.BikeReadRepository.Binding;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-BIK-02 지정 지역 자전거의 상세. 중앙 조회에는 상태·사유만 제공한다. */
@Service
@RequiredArgsConstructor
public class GetBike {
    private final BikeReadRepository bikes;
    private final DeploymentNames names;
    private final DatabaseTime databaseTime;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BikeLookup.Detail execute(String ref, boolean central) {
        String tenant = names.tenantId().orElseThrow().value();
        BikeNumber.requireRef(ref, tenant);
        var bike = bikes.find(ref).orElseThrow(() -> new BusinessException(BIK_NOT_FOUND));
        var reasons = bikes.reasons(List.of(bike.bikeId())).getOrDefault(bike.bikeId(), List.of());
        var item = new BikeLookup.Item(bike.bikeNo(), tenant, bike.bikeType(), bike.operationStatus(), reasons);
        if (central) return new BikeLookup.Detail(item, null, List.of(), null);
        var bindings = bikes.bindings(bike.bikeId(), databaseTime.now());
        var current = bindings.stream()
                .filter(b -> b.keyState().equals("CURRENT"))
                .map(Binding::bindingId)
                .findFirst()
                .orElse(null);
        var nextReplacement = current == null
                ? null
                : bindings.stream()
                        .filter(b -> b.keyState().equals("PREVIOUS"))
                        .findFirst()
                        .map(Binding::expiresAt)
                        .orElse(null);
        return new BikeLookup.Detail(item, current, bindings, nextReplacement);
    }
}
