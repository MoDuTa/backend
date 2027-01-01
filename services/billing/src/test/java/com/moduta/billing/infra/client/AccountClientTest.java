package com.moduta.billing.infra.client;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.billing.application.port.AccountPort;
import com.moduta.billing.application.port.AccountPort.OperatorPage;
import com.moduta.billing.domain.opscase.ListedOperator;
import com.moduta.billing.domain.opscase.OperatorState;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.testsupport.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 응답은 account API 명세서의 예시를 옮긴 것이다. */
@IntegrationTest
@SpringBootTest
class AccountClientTest {

    private static final String OPERATORS = "/internal/account/billing-operators";

    @RegisterExtension
    static final WireMockExtension ACCOUNT = WireMockExtension.newInstance().build();

    @Autowired
    AccountPort accounts;

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.account.central", ACCOUNT::getPort);
    }

    @Test
    @DisplayName("API-ACC-64 청구 담당 계정을 받고 다음 쪽은 받은 커서로 잇는다")
    void listsOperators() {
        stub("""
                {"data":[{"accountId":"OP1","status":"ACTIVE","stateVersion":3},
                         {"accountId":"OP2","status":"STOPPED","stateVersion":2}],
                 "page":{"nextCursor":"next","size":100}}""");

        assertThat(accounts.listBillingOperators(null))
                .isEqualTo(new OperatorPage(
                        List.of(
                                new ListedOperator("OP1", OperatorState.of("OP1", "ACTIVE", 3L)),
                                new ListedOperator("OP2", OperatorState.of("OP2", "STOPPED", 2L))),
                        "next"));
        ACCOUNT.verify(getRequestedFor(urlPathEqualTo(OPERATORS))
                .withQueryParam("cursor", absent())
                .withHeader("X-Tenant-ID", absent())
                .withHeader("X-Internal-Service", equalTo("billing")));

        accounts.listBillingOperators("next");
        ACCOUNT.verify(getRequestedFor(urlPathEqualTo(OPERATORS)).withQueryParam("cursor", equalTo("next")));
    }

    @Test
    @DisplayName("API-ACC-64 한 계정의 상태를 읽을 수 없어도 나머지를 받고, 그 계정도 목록에 있는 것으로 본다")
    void keepsUnreadable() {
        stub("""
                {"data":[{"accountId":"OP1","status":"UNKNOWN","stateVersion":3},
                         {"accountId":"OP2","status":"ACTIVE","stateVersion":2}],
                 "page":{"nextCursor":null,"size":100}}""");

        assertThat(accounts.listBillingOperators(null).operators())
                .containsExactly(
                        new ListedOperator("OP1", null),
                        new ListedOperator("OP2", OperatorState.of("OP2", "ACTIVE", 2L)));
    }

    @Test
    @DisplayName("API-ACC-64 응답하지 않거나 쪽 정보가 없으면 끝까지 받은 것으로 보지 않는다")
    void refusesBroken() {
        ACCOUNT.stubFor(get(urlPathEqualTo(OPERATORS)).willReturn(serverError()));
        assertThatExceptionOfType(RemoteCallException.class).isThrownBy(() -> accounts.listBillingOperators(null));

        stub("""
                {"data":[]}""");
        assertThatIllegalArgumentException().isThrownBy(() -> accounts.listBillingOperators(null));
        stub("""
                {"data":[{"status":"ACTIVE","stateVersion":2}],"page":{"nextCursor":null,"size":100}}""");
        assertThatIllegalArgumentException().isThrownBy(() -> accounts.listBillingOperators(null));
    }

    private static void stub(String body) {
        ACCOUNT.stubFor(get(urlPathEqualTo(OPERATORS)).willReturn(okJson(body)));
    }
}
