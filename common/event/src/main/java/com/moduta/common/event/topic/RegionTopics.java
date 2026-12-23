package com.moduta.common.event.topic;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.service.ServiceModule;
import java.util.List;

/**
 * 받을 지역 토픽의 이름을 만든다(디렉터리 설계 4.12). 중앙 서비스는 {@code moduta.tenants}의 지자체 전부, 지역 서비스는 자기 지자체 하나다.
 *
 * <pre>{@code
 * @KafkaListener(topics = "#{@regionTopics.of('rental', 'ride-ended')}")
 * }</pre>
 */
public final class RegionTopics {

    private final List<TenantId> tenants;

    RegionTopics(List<TenantId> tenants) {
        this.tenants = tenants;
    }

    /**
     * 받을 토픽의 전체 이름을 지자체마다 하나씩 만든다.
     *
     * @param service 보내는 지역 서비스({@code rental})
     * @param event 이벤트 이름({@code ride-ended})
     */
    public String[] of(String service, String event) {
        if (tenants.isEmpty()) {
            throw new IllegalStateException("지역 토픽을 받는 중앙 서비스에는 moduta.tenants가 필요합니다");
        }
        // 이름이 틀리면 오지 않을 토픽을 조용히 기다리게 되므로 배치표에 있는지 확인한다
        ServiceModule.of(DeploymentNames.region(service, tenants.getFirst()));
        return tenants.stream()
                .map(tenant -> DeploymentNames.region(service, tenant).topic(event))
                .toArray(String[]::new);
    }
}
