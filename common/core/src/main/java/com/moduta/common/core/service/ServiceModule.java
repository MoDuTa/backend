package com.moduta.common.core.service;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.DeploymentScope;
import com.moduta.common.core.deployment.TenantId;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** 모듈 19개의 고정 배치표와 호출 전용 인프라 작업(디렉터리 설계 2장, 7.5). 서비스 이름은 rental만 두 모듈이 함께 쓴다. */
public enum ServiceModule {
    GATEWAY("gateway", DeploymentScope.CENTRAL, "GWY"),
    ACCOUNT("account", DeploymentScope.CENTRAL, "ACC"),
    TENANT("tenant", DeploymentScope.CENTRAL, "TNT"),
    POLICY("policy", DeploymentScope.CENTRAL, "POL"),
    NOTIFICATION("notification", DeploymentScope.CENTRAL, "NTF"),
    BILLING("billing", DeploymentScope.CENTRAL, "BIL"),
    PAYMENT("payment", DeploymentScope.CENTRAL, "PAY"),
    SETTLEMENT("settlement", DeploymentScope.CENTRAL, "SET"),
    MILEAGE("mileage", DeploymentScope.CENTRAL, "MIL"),
    STATISTICS("statistics", DeploymentScope.CENTRAL, "STT"),
    SIMULATOR("simulator", DeploymentScope.CENTRAL, "SIM"),
    RENTAL_CENTRAL("rental", DeploymentScope.CENTRAL, "RNT"),
    RENTAL_REGIONAL("rental", DeploymentScope.REGION, "RNT"),
    STATION("station", DeploymentScope.REGION, "STN"),
    BIKE("bike", DeploymentScope.REGION, "BIK"),
    INTEGRATION("integration", DeploymentScope.REGION, "ITG"),
    FIELD_OPS("field-ops", DeploymentScope.REGION, "FOP"),
    REPORT("report", DeploymentScope.REGION, "RPT"),
    PREDICTION("prediction", DeploymentScope.REGION, "PRD"),
    INFRA("infra", DeploymentScope.CENTRAL, "INF");

    // infra.central은 토큰을 찾는 식별자다. 기동과 호출 대상 조회에는 배치표만 쓴다.
    private static final List<ServiceModule> MODULES =
            Arrays.stream(values()).filter(module -> module != INFRA).toList();

    private final String serviceName;
    private final DeploymentScope scope;
    private final String errorPrefix;

    ServiceModule(String serviceName, DeploymentScope scope, String errorPrefix) {
        this.serviceName = serviceName;
        this.scope = scope;
        this.errorPrefix = errorPrefix;
    }

    /** 이 배포가 어느 모듈인지 */
    public static ServiceModule of(DeploymentNames self) {
        DeploymentScope scope = self.tenantId().isPresent() ? DeploymentScope.REGION : DeploymentScope.CENTRAL;
        return MODULES.stream()
                .filter(module -> module.serviceName.equals(self.serviceName()) && module.scope == scope)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("디렉터리 설계 2장의 배치표에 없는 서비스입니다: " + self.address()));
    }

    /** 모듈 이름({@code billing}, {@code rental-central})으로 찾는다. */
    public static Optional<ServiceModule> ofModuleName(String moduleName) {
        return MODULES.stream()
                .filter(module -> module.moduleName().equals(moduleName))
                .findFirst();
    }

    /**
     * 받은 {@code X-Internal-Service} 이름을 쓰는 호출자. 없는 이름이면 비어 있다.
     *
     * <p>rental은 중앙과 지역 두 모듈이 나온다. 어느 쪽이 불렀는지는 토큰으로 가린다(디렉터리 설계 7.5).
     */
    public static List<ServiceModule> named(String serviceName) {
        return Arrays.stream(values())
                .filter(module -> module.serviceName.equals(serviceName))
                .toList();
    }

    /** {@code X-Internal-Service}, 주소, 토픽에 쓰는 이름 */
    public String serviceName() {
        return serviceName;
    }

    /** Gradle 모듈 이름. 부를 상대를 하나로 정할 때 쓴다. */
    public String moduleName() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public DeploymentScope scope() {
        return scope;
    }

    public boolean isRegional() {
        return scope == DeploymentScope.REGION;
    }

    /** 오류 코드 앞에 붙는 서비스 코드 */
    public String errorPrefix() {
        return errorPrefix;
    }

    /** 중앙 모듈의 배포 이름 */
    public DeploymentNames central() {
        if (isRegional()) {
            throw new IllegalStateException(moduleName() + "은(는) 지역 서비스라 지자체 번호가 필요합니다");
        }
        return DeploymentNames.central(serviceName);
    }

    /** 지역 모듈의 배포 이름 */
    public DeploymentNames region(TenantId tenantId) {
        if (!isRegional()) {
            throw new IllegalStateException(moduleName() + "은(는) 중앙 서비스라 지자체 번호를 쓰지 않습니다");
        }
        return DeploymentNames.region(serviceName, tenantId);
    }
}
