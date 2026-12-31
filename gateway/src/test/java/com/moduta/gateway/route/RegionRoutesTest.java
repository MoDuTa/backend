package com.moduta.gateway.route;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.gateway.route.GatewayRules.Region;
import com.moduta.gateway.session.VerifiedSession;
import java.io.IOException;
import java.nio.file.*;
import java.util.Map;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;

class RegionRoutesTest {
    @TempDir
    Path directory;

    @EnableConfigurationProperties(GatewayRules.class)
    static class Rules {}

    private ApplicationContextRunner gateway() {
        return new ApplicationContextRunner()
                .withUserConfiguration(
                        DeploymentAutoConfiguration.class, Rules.class, RegionRoutes.class, Destinations.class)
                .withPropertyValues(
                        "moduta.service-name=gateway",
                        "moduta.scope=CENTRAL",
                        "moduta.gateway.regions-file=" + directory.resolve("routes.yaml"));
    }

    @Test
    @DisplayName("F-GWY-01 D-GWY-30 운영에서는 다른 설정에 지역·포트가 있어도 마운트 파일이 없으면 기동하지 않는다")
    void missingFile() {
        gateway()
                .withPropertyValues("moduta.gateway.regions[001]=ACTIVE", "moduta.local.ports[rental.region-001]=8301")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasRootCauseInstanceOf(NoSuchFileException.class));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "addresses: {}\nhistory: {}",
                "moduta: {gateway: {regions: {}}}",
                "moduta: {gateway: {regions: {'001': ACTIVE}, rules: []}}",
                "moduta: {gateway: {regions: {'001': ACTIVE}}}\n---\nspring: {}",
                "moduta: {gateway: {regions: {'001': ACTIVE, '001': BLOCKED}}}",
                "moduta: {gateway: {regions: [ACTIVE]}}",
                "moduta: ["
            })
    @DisplayName("F-GWY-01 D-GWY-30 빈 설정·이전 주소 형식·권한 규칙 혼입·중복·깨진 파일은 기동을 막는다")
    void invalidDocument(String yaml) throws IOException {
        assertRejected(yaml);
    }

    private void assertRejected(String yaml) throws IOException {
        Files.writeString(directory.resolve("routes.yaml"), yaml);
        gateway().run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("Gateway 지역 설정"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "001: ACTIVE",
                "123: ACTIVE",
                "'000': ACTIVE",
                "'02': ACTIVE",
                "'1000': ACTIVE",
                "'00X': ACTIVE",
                "'001': active",
                "'001': UNKNOWN",
                "'001': null",
                "'001': {address: http://localhost}"
            })
    @DisplayName("F-GWY-01 D-GWY-30 일부 번호·상태만 잘못돼도 전체 설정을 거부한다")
    void invalidRegion(String entry) throws IOException {
        assertRejected("moduta:\n  gateway:\n    regions:\n      \"002\": ACTIVE\n      " + entry);
    }

    @Test
    @DisplayName("F-GWY-01 D-GWY-30 배포 주소는 Gateway가 만들고 RT-GWY-14~16은 철거한 지자체 번호를 유지한다")
    void clusterAddresses() throws IOException {
        Files.writeString(directory.resolve("routes.yaml"), """
                moduta:
                  gateway:
                    regions:
                      "001": REMOVED
                      "999": ACTIVE
                """);
        var rules = new YamlPropertySourceLoader()
                .load("routes", new ClassPathResource("routes.yaml"))
                .getFirst();
        gateway()
                .withInitializer(
                        context -> context.getEnvironment().getPropertySources().addLast(rules))
                .run(context -> {
                    var destinations = context.getBean(Destinations.class);
                    var routes = context.getBean(GatewayRules.class).compile();
                    String regional = "/me/rental/rides/999-R1";
                    var rule = GatewayRules.match(routes, "GET", "/api" + regional);
                    assertThat(destinations.resolve(rule, regional, "999", null))
                            .isEqualTo(new Destinations.Target("http://rental.region-999:8080", "999"));
                    Map.of(
                                    "/me/rental-history/rides/001-R1",
                                    "CITIZEN",
                                    "/admin/rental-history/rentals/001-R1",
                                    "TENANT_MASTER",
                                    "/central/rental-history/rentals/001-R1",
                                    "CENTRAL_MASTER")
                            .forEach((path, role) -> {
                                var user = VerifiedSession.builder()
                                        .roleCode(role)
                                        .accountStatus("ACTIVE")
                                        .sessionType("NORMAL")
                                        .tenantId(role.equals("TENANT_MASTER") ? "001" : null)
                                        .build();
                                var history = GatewayRules.match(routes, "GET", "/api" + path);
                                history.authorize(user);
                                assertThat(destinations.resolve(history, path, "001", user))
                                        .isEqualTo(new Destinations.Target("http://rental.central:8080", "001"));
                            });
                });
    }

    @Test
    @DisplayName("F-GWY-02 D-GWY-30 local 프로필은 파일 없이 포트 표를 쓰고 명시한 차단을 우선한다")
    void localPorts() {
        gateway()
                .withPropertyValues(
                        "spring.profiles.active=local",
                        "moduta.local.ports[rental.region-001]=8301",
                        "moduta.local.ports[rental.region-002]=8302",
                        "moduta.gateway.regions[002]=BLOCKED")
                .run(context -> {
                    var regions = context.getBean(RegionRoutes.class);
                    assertThat(regions.find("001")).isEqualTo(Region.ACTIVE);
                    assertThat(regions.find("002")).isEqualTo(Region.BLOCKED);
                    assertThat(regions.find("003")).isNull();
                });
    }
}
