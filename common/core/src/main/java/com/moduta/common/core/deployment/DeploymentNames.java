package com.moduta.common.core.deployment;

import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** 서비스 이름, 구역, 지자체 번호에서 주소·스키마·토픽·컨슈머 그룹 이름을 만든다(디렉터리 설계 7.1). */
public final class DeploymentNames {

    private static final Pattern SERVICE_NAME = Pattern.compile("[a-z]+(-[a-z]+)*");

    private final String serviceName;
    private final @Nullable TenantId tenantId;

    private DeploymentNames(String serviceName, @Nullable TenantId tenantId) {
        if (!SERVICE_NAME.matcher(serviceName).matches()) {
            throw new IllegalArgumentException("moduta.service-name은 소문자 kebab-case여야 합니다: " + serviceName);
        }
        this.serviceName = serviceName;
        this.tenantId = tenantId;
    }

    public static DeploymentNames central(String serviceName) {
        return new DeploymentNames(serviceName, null);
    }

    public static DeploymentNames region(String serviceName, TenantId tenantId) {
        return new DeploymentNames(serviceName, tenantId);
    }

    public static DeploymentNames from(ModutaProperties properties) {
        String tenantId = properties.tenantId();
        return switch (properties.scope()) {
            case CENTRAL -> {
                if (tenantId != null) {
                    throw new IllegalStateException("중앙 서비스에는 moduta.tenant-id를 넣지 않습니다");
                }
                yield central(properties.serviceName());
            }
            case REGION -> {
                if (tenantId == null) {
                    throw new IllegalStateException("지역 서비스에는 moduta.tenant-id가 필요합니다");
                }
                yield region(properties.serviceName(), new TenantId(tenantId));
            }
        };
    }

    public String serviceName() {
        return serviceName;
    }

    /** 이 배포의 지자체 번호. 중앙 서비스면 비어 있다. */
    public Optional<TenantId> tenantId() {
        return Optional.ofNullable(tenantId);
    }

    /** {@code billing.central}, {@code rental.region-001} */
    public String address() {
        return serviceName + "." + namespace();
    }

    /** 배포된 곳. {@code central}, {@code region-001} */
    public String namespace() {
        return tenantId == null ? "central" : "region-" + tenantId;
    }

    /** {@code central_billing}, {@code r001_field_ops} */
    public String schema() {
        return (tenantId == null ? "central_" : "r" + tenantId + "_") + serviceName.replace('-', '_');
    }

    /** 서비스가 떠 있는 동안 쓰는 DB 계정. 행만 다룬다. {@code r001_rental_app} */
    public String databaseUser() {
        return schema() + "_app";
    }

    /** 테이블 구조를 바꿀 때만 쓰는 DB 계정. 스키마를 소유한다. {@code r001_rental_flyway} */
    public String migrationUser() {
        return schema() + "_flyway";
    }

    /** {@code central.billing.charge-processed}, {@code 001.rental.ride-ended} */
    public String topic(String event) {
        return (tenantId == null ? "central" : tenantId.value()) + "." + serviceName + "." + event;
    }

    /** {@code billing-central}, {@code rental-001} */
    public String consumerGroup() {
        return serviceName + "-" + (tenantId == null ? "central" : tenantId.value());
    }
}
