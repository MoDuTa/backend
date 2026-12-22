package com.moduta.common.core.deployment;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/** 서비스 주소({@code billing.central})를 부를 수 있는 URL로 바꾼다. 로컬에서는 포트 표로 찾는다. */
public final class ServiceAddresses {

    private final @Nullable Map<String, Integer> localPorts;

    private ServiceAddresses(@Nullable Map<String, Integer> localPorts) {
        this.localPorts = localPorts;
    }

    public static ServiceAddresses cluster() {
        return new ServiceAddresses(null);
    }

    public static ServiceAddresses local(Map<String, Integer> ports) {
        return new ServiceAddresses(Map.copyOf(ports));
    }

    public String baseUrl(DeploymentNames target) {
        String address = target.address();
        return localPorts == null ? "http://" + address : "http://localhost:" + localPort(localPorts, address);
    }

    static int localPort(Map<String, Integer> ports, String address) {
        Integer port = ports.get(address);
        if (port == null) {
            throw new IllegalStateException("local/local.yaml의 moduta.local.ports에 " + address + "가 없습니다");
        }
        return port;
    }
}
