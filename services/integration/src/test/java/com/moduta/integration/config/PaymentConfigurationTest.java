package com.moduta.integration.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

import com.moduta.integration.infra.RightsClients;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import tools.jackson.databind.json.JsonMapper;

class PaymentConfigurationTest {
    @Test
    @org.junit.jupiter.api.DisplayName("API-PAY-15·16 결제 저장과 조회 요청 형식")
    void requests() {
        var builder = RestClient.builder().baseUrl("http://localhost");
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(builder.build()))
                .build()
                .createClient(RightsClients.Payment.class);
        var json = JsonMapper.builder().build();
        var adapter = new PaymentConfiguration().legacyPayment(client, json, Map.of("SOURCE", Map.of("card", "CARD")));
        assertThat(adapter.methodType("SOURCE", "card")).contains("CARD");
        assertThat(adapter.methodType("other", "card")).isEmpty();
        var id = "0194142b-1000-7000-8000-000000000001";
        var input = json.createObjectNode().put("reflectRequestId", id).put("legacyOrgId", "ORG");
        var url = "http://localhost/internal/payment/migrated-payments";
        server.expect(requestTo(url))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Idempotency-Key", id))
                .andExpect(content().json(input.toString()))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        var lookup = json.createObjectNode().put("tenantId", "001");
        lookup.putArray("reflectRequestIds").add(id);
        server.expect(requestTo(url + "/result-queries"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json(lookup.toString()))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        adapter.send(id, input);
        adapter.find("001", id);
        server.verify();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"001", "999", "NONE"})
    @org.junit.jupiter.api.DisplayName("API-PAY-16 같은 지역의 최초 요청만 조회")
    void linked(String region) {
        var client = org.mockito.Mockito.mock(RightsClients.Payment.class);
        var json = JsonMapper.builder().build();
        var adapter = new PaymentConfiguration().legacyPayment(client, json, Map.of());
        var body = json.createObjectNode().put("tenantId", "001");
        var response = json.createObjectNode();
        var data = response.putObject("data")
                .put("reflectRequestId", "retry")
                .put("outcome", "LINKED")
                .put("paymentId", "id")
                .put("firstReflectRequestId", "original");
        var saved = data.putObject("saved").put("tenantId", region.equals("NONE") ? "001" : region);
        org.mockito.Mockito.when(client.send("retry", body)).thenReturn(response);
        var query = json.createObjectNode().put("tenantId", "001");
        query.putArray("reflectRequestIds").add("original");
        var reply = json.createObjectNode();
        var row = reply.putObject("data").putArray("items").addObject().put("reflectRequestId", "original");
        if (region.equals("NONE")) row.put("outcome", "NONE");
        else row.put("outcome", "SAVED").put("paymentId", "id").set("saved", saved);
        org.mockito.Mockito.when(client.find(query)).thenReturn(reply);
        if (region.equals("NONE"))
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.send("retry", body))
                    .isInstanceOf(IllegalStateException.class);
        else assertThat(adapter.send("retry", body)).isEqualTo(response);
        org.mockito.Mockito.verify(client, org.mockito.Mockito.times(region.equals("999") ? 0 : 1))
                .find(query);
    }

    @Test
    @org.junit.jupiter.api.DisplayName("API-PAY-15 대괄호로 등록한 한글 결제 수단 원문 보존")
    void bindMethod() {
        var source = new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(
                Map.of("moduta.migration.payment.methods[SOURCE][신용 카드/앱]", "CARD"));
        var binder = new org.springframework.boot.context.properties.bind.Binder(source);
        Map<String, Map<String, String>> methods = binder.bind(
                        "moduta.migration.payment.methods",
                        org.springframework.boot.context.properties.bind.Bindable.<Map<String, Map<String, String>>>of(
                                org.springframework.core.ResolvableType.forType(
                                        new org.springframework.core.ParameterizedTypeReference<
                                                Map<String, Map<String, String>>>() {})))
                .get();
        var adapter = new PaymentConfiguration()
                .legacyPayment(
                        org.mockito.Mockito.mock(RightsClients.Payment.class),
                        JsonMapper.builder().build(),
                        methods);
        assertThat(adapter.methodType("SOURCE", "신용 카드/앱")).contains("CARD");
        assertThat(adapter.methodType("SOURCE", "신용카드")).isEmpty();
    }
}
