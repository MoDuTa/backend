package com.moduta.common.core.deployment;

import com.moduta.common.core.service.ServiceModule;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** 서비스 주소({@code billing.central})를 부를 수 있는 URL로 바꾼다. 로컬에서는 포트 표로 찾는다. */
public final class ServiceAddresses {

    private final @Nullable Map<String, Integer> localPorts;

    private final int servicePort;

    private ServiceAddresses(@Nullable Map<String, Integer> localPorts, int servicePort) {
        this.servicePort = servicePort;
        this.localPorts = localPorts;
    }

    public static ServiceAddresses cluster(int servicePort) {
        return new ServiceAddresses(null, servicePort);
    }

    public static ServiceAddresses local(Map<String, Integer> ports) {
        return new ServiceAddresses(Map.copyOf(ports), 0);
    }

    public String baseUrl(DeploymentNames target) {
        if (ServiceModule.INFRA.serviceName().equals(target.serviceName())) {
            throw new IllegalStateException("infra는 호출 전용이라 서비스 주소가 없습니다");
        }
        String address = target.address();
        return localPorts == null
                ? "http://" + address + ":" + servicePort
                : "http://localhost:" + localPort(localPorts, address);
    }

    static int localPort(Map<String, Integer> ports, String address) {
        Integer port = ports.get(address);
        if (port == null) {
            throw new IllegalStateException("local/local.yaml의 moduta.local.ports에 " + address + "가 없습니다");
        }
        return port;
    }
}
