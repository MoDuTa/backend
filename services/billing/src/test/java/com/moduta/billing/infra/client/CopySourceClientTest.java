package com.moduta.billing.infra.client;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.billing.application.port.PolicyPort;
import com.moduta.billing.application.port.TenantPort;
import com.moduta.billing.domain.copy.ListedTenant;
import com.moduta.billing.domain.copy.PassProduct;
import com.moduta.billing.domain.copy.PolicySnapshot;
import com.moduta.billing.domain.copy.PolicyVersion;
import com.moduta.billing.domain.copy.TenantName;
import com.moduta.billing.domain.copy.TenantStatusUpdate;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.testsupport.IntegrationTest;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 응답은 상대 API 명세서의 예시를 옮긴 것이다. */
@IntegrationTest
@SpringBootTest
class CopySourceClientTest {

    private static final String CHANGE_ORDERS = "/internal/policy/change-orders";
    private static final String SNAPSHOT = "/internal/policy/tenants/001/policy-snapshot";
    private static final String TENANTS = "/internal/tenant/tenants";
    private static final String TENANT_STATUS = "/internal/tenant/tenants/001/status";
    private static final String VERSION = """
            {"versionId":"%s","changeNo":%d,"effectiveAt":"%s","chargeUnitMinutes":5,"unitFee":200,
             "graceMinutes":5,"feeCap":null,"theftHours":4,"lossHours":24,"refundDays":7,"refundType":"NONE",
             "products":[{"productCode":"PASS_1DAY","productName":"1일권","productType":"DAY","price":1000,
                          "rideMinutes":60,"validityDays":1,"saleStatus":"%s"}]}""";

    @RegisterExtension
    static final WireMockExtension SOURCE = WireMockExtension.newInstance().build();

    @Autowired
    PolicyPort policies;

    @Autowired
    TenantPort tenants;

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.policy.central", SOURCE::getPort);
        registry.add("moduta.local.ports.tenant.central", SOURCE::getPort);
    }

    @Test
    @DisplayName("API-POL-18 지자체를 정하지 않고 모든 지자체의 마지막 변경 순서를 받는다")
    void listsChangeOrders() {
        SOURCE.stubFor(get(urlPathEqualTo(CHANGE_ORDERS)).willReturn(okJson("""
                {"data":[{"tenantId":"001","lastChangeNo":3},{"tenantId":"015","lastChangeNo":7}]}""")));

        assertThat(policies.listLastChangeNos()).isEqualTo(Map.of("001", 3L, "015", 7L));
        SOURCE.verify(getRequestedFor(urlPathEqualTo(CHANGE_ORDERS))
                .withQueryParam("tenantId", absent())
                .withHeader("X-Tenant-ID", absent())
                .withHeader("X-Internal-Service", equalTo("billing")));
    }

    @Test
    @DisplayName("API-POL-19 현재 버전과 시행 예정 버전에서 환불 기준과 상품을 읽고, 판매 중지 상품은 팔지 않는 것으로 둔다")
    void readsSnapshot() {
        stubSnapshot(
                "001",
                VERSION.formatted("V3", 3, "2026-12-19T11:00:00+09:00", "SELLING"),
                VERSION.formatted("V4", 4, "2027-01-20T00:00:00+09:00", "STOPPED"));

        assertThat(policies.findSnapshot("001"))
                .contains(new PolicySnapshot(
                        4,
                        version("V3", 3, "2026-12-19T02:00:00Z", true),
                        List.of(version("V4", 4, "2027-01-19T15:00:00Z", false))));
    }

    @Test
    @DisplayName("API-POL-19 현재 버전이 없으면 null을 받고, 정책 이력이 없는 지자체면 빈 답이 된다")
    void readsMissing() {
        stubSnapshot("001", "null", "");
        assertThat(policies.findSnapshot("001")).contains(new PolicySnapshot(4, null, List.of()));

        stubError(SNAPSHOT, 404, "POL_TENANT_NOT_FOUND");
        assertThat(policies.findSnapshot("001")).isEmpty();
    }

    @Test
    @DisplayName("API-POL-18·19 원본을 확인하지 못했거나 계약과 다른 답이면 예외로 알린다")
    void refusesBrokenPolicy() {
        stubError(CHANGE_ORDERS, 503, "POL_SNAPSHOT_UNAVAILABLE");
        stubError(SNAPSHOT, 503, "POL_SNAPSHOT_UNAVAILABLE");
        assertThatExceptionOfType(RemoteCallException.class).isThrownBy(policies::listLastChangeNos);
        assertThatExceptionOfType(RemoteCallException.class).isThrownBy(() -> policies.findSnapshot("001"));

        stubSnapshot("002", "null", "");
        assertThatIllegalArgumentException().isThrownBy(() -> policies.findSnapshot("001"));
        stubSnapshot("001", VERSION.formatted("V3", 3, "2026-12-19T11:00:00+09:00", "UNKNOWN"), "");
        assertThatIllegalArgumentException().isThrownBy(() -> policies.findSnapshot("001"));
    }

    @Test
    @DisplayName("API-TNT-30 모든 지자체의 이름과 정보 변경 번호를 받고, 건수가 맞지 않으면 전체로 보지 않는다")
    void listsTenants() {
        String body = """
                {"data":{"totalCount":%d,"tenants":[{"tenantId":"001","tenantName":"가람시","infoChangeNo":1},
                                                    {"tenantId":"015","tenantName":"가람특례시","infoChangeNo":2}],
                         "checkedAt":"2026-12-19T03:00:00+09:00"}}""";
        SOURCE.stubFor(get(urlPathEqualTo(TENANTS)).willReturn(okJson(body.formatted(2))));
        assertThat(tenants.listTenants())
                .containsExactly(
                        new ListedTenant("001", TenantName.of("001", "가람시", 1L)),
                        new ListedTenant("015", TenantName.of("015", "가람특례시", 2L)));

        SOURCE.stubFor(get(urlPathEqualTo(TENANTS)).willReturn(okJson(body.formatted(3))));
        assertThatIllegalArgumentException().isThrownBy(tenants::listTenants);
    }

    @Test
    @DisplayName("API-TNT-30 이름은 길이를 제한하지 않고, 한 지자체의 이름이 계약과 달라도 나머지를 받는다")
    void listsTenantsWithBrokenName() {
        String longName = "가".repeat(101);
        SOURCE.stubFor(get(urlPathEqualTo(TENANTS)).willReturn(okJson("""
                {"data":{"totalCount":2,"tenants":[{"tenantId":"001","tenantName":" ","infoChangeNo":1},
                                                   {"tenantId":"015","tenantName":"%s","infoChangeNo":2}],
                         "checkedAt":"2026-12-19T03:00:00+09:00"}}""".formatted(longName))));

        assertThat(tenants.listTenants())
                .containsExactly(
                        new ListedTenant("001", null), new ListedTenant("015", TenantName.of("015", longName, 2L)));
    }

    @Test
    @DisplayName("API-TNT-29 현재 상태와 예정의 이용권 구매 판정값을 읽는다")
    void readsTenantStatus() {
        SOURCE.stubFor(get(urlPathEqualTo(TENANT_STATUS)).willReturn(okJson("""
                {"data":{"tenantId":"001","operationStatus":"ACTIVE",
                         "flags":{"isSelectable":true,"isPurchaseAllowed":true,"isRentalAllowed":true},
                         "appliedNo":3,"appliedAt":"2026-12-19T11:00:04+09:00","latestChangeNo":5,
                         "reservation":{"reservationNo":5,"targetStatus":"PAUSED",
                                        "effectiveAt":"2026-12-20T15:00:00+09:00",
                                        "flags":{"isSelectable":false,"isPurchaseAllowed":false}},
                         "checkedAt":"2026-12-19T12:00:00+09:00"}}""")));

        assertThat(tenants.findStatus("001"))
                .contains(TenantStatusUpdate.fromSource(
                        "001",
                        5L,
                        TenantStatusUpdate.applied(
                                3L, "ACTIVE", OffsetDateTime.parse("2026-12-19T11:00:04+09:00"), true),
                        TenantStatusUpdate.reservation(
                                5L, "PAUSED", OffsetDateTime.parse("2026-12-20T15:00:00+09:00"), false)));
    }

    @Test
    @DisplayName("API-TNT-29 없는 지자체면 빈 답이 되고, 원본을 확인하지 못했으면 예외로 알린다")
    void refusesBrokenTenant() {
        stubError(TENANT_STATUS, 404, "TNT_TENANT_NOT_FOUND");
        assertThat(tenants.findStatus("001")).isEmpty();

        stubError(TENANT_STATUS, 503, "TNT_SOURCE_UNAVAILABLE");
        assertThatExceptionOfType(RemoteCallException.class).isThrownBy(() -> tenants.findStatus("001"));
    }

    private static PolicyVersion version(String versionId, long changeNo, String effectiveAt, boolean isOnSale) {
        return PolicyVersion.of(
                versionId,
                changeNo,
                OffsetDateTime.parse(effectiveAt),
                7,
                "NONE",
                List.of(new PassProduct("PASS_1DAY", "1일권", 1000, 60, 1, isOnSale)));
    }

    private static void stubSnapshot(String tenantId, String current, String planned) {
        SOURCE.stubFor(get(urlPathEqualTo(SNAPSHOT)).willReturn(okJson("""
                {"data":{"tenantId":"%s","lastChangeNo":4,"readAt":"2026-12-19T11:40:00+09:00",
                         "currentVersion":%s,"plannedVersions":[%s]}}""".formatted(tenantId, current, planned))));
    }

    private static void stubError(String path, int status, String code) {
        SOURCE.stubFor(get(urlPathEqualTo(path)).willReturn(jsonResponse("""
                {"code":"%s","message":"오류"}""".formatted(code), status)));
    }
}
