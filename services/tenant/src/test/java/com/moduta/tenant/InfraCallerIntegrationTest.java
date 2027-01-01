package com.moduta.tenant;

import static com.moduta.common.core.http.ModutaHeaders.*;
import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.RedisTestConfiguration;
import com.moduta.common.web.auth.TrustedRequest;
import com.moduta.common.web.testing.TrustedRequests;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-TNT-17 지역 서비스 배포 결과 반영, F-TNT-12 정리 확인의 인프라 호출 권한(공통 규격 3.2). */
@SpringBootTest
@IntegrationTest
@AutoConfigureMockMvc
@Import(RedisTestConfiguration.class)
class InfraCallerIntegrationTest {

    private static final String DEPLOY = "/internal/tenant/tenants/001/deployment-jobs/job-a/eligibility";
    private static final String TEARDOWN = "/internal/tenant/tenants/001/teardown-jobs/job-b/approval";
    private static final String VERIFICATION = "/internal/tenant/tenants/001/gateway-verification";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @TestConfiguration(proxyBeanMethods = false)
    @RestController
    static class Probe {
        @GetMapping("/tenant/probe")
        String external() {
            return "external";
        }
    }

    private static TrustedRequests infra() {
        return fromService(INFRA).header(REQUEST_ID, "infra-243");
    }

    private void denied(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TNT_CALLER_DENIED"));
    }

    @Test
    @DisplayName("F-TNT-17 API-TNT-33 배포 조회는 infra.central의 토큰과 요청 번호로 인증한다")
    void authenticatesDeployment() throws Exception {
        jdbc.sql("""
                INSERT INTO tenant(tenant_id,tenant_name,official_code,south_latitude,west_longitude,north_latitude,east_longitude,
                    operation_status,deployment_status,master_issuance_status)
                VALUES ('001','A','100',35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED')
                """).update();
        mvc.perform(get(DEPLOY).with(infra()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reasonCode").value("JOB_MISMATCH"));
    }

    @Test
    @DisplayName("F-TNT-12 철거 조회는 infra.central의 토큰과 요청 번호로 인증한다")
    void authenticatesInfra() throws Exception {
        jdbc.sql("""
                INSERT INTO tenant(tenant_id,tenant_name,official_code,south_latitude,west_longitude,north_latitude,east_longitude,
                    operation_status,deployment_status,master_issuance_status)
                VALUES ('001','A','100',35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED')
                """).update();
        var result = mvc.perform(get(TEARDOWN).with(infra()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isApproved").value(false))
                .andExpect(jsonPath("$.data.reasonCode").value("JOB_MISMATCH"))
                .andReturn();
        assertThat(Objects.requireNonNull(TrustedRequest.find(result.getRequest()))
                        .callerNames()
                        .address())
                .isEqualTo("infra.central");
    }

    @ParameterizedTest
    @ValueSource(strings = {DEPLOY, TEARDOWN, VERIFICATION})
    @DisplayName("F-TNT-17·12 내부 인증 헤더 누락·오류와 양방향 호출자 사칭을 거절한다")
    void checksCredentials(String path) throws Exception {
        denied(get(path).with(infra()).with(request -> {
            request.removeHeader(INTERNAL_SERVICE);
            return request;
        }));
        denied(get(path).header(INTERNAL_SERVICE, "infra").header(REQUEST_ID, "req-1"));
        denied(get(path).with(infra().header(INTERNAL_TOKEN, "invalid")));
        denied(get(path)
                .with(fromService(POLICY).header(INTERNAL_SERVICE, "infra").header(REQUEST_ID, "req-1")));
        denied(get("/internal/tenant/tenants").with(infra().header(INTERNAL_SERVICE, "policy")));
        denied(get(path).with(fromService(POLICY).header(REQUEST_ID, "req-1")));
    }

    @ParameterizedTest
    @ValueSource(strings = {DEPLOY, TEARDOWN, VERIFICATION})
    @DisplayName("공통 규격 3.2 infra는 유효한 요청 번호가 필수이고 지자체 헤더를 보내지 않는다")
    @ExtendWith(OutputCaptureExtension.class)
    void checksInfraHeaders(String path, CapturedOutput output) throws Exception {
        denied(get(path).with(fromService(INFRA)));
        denied(get(path).with(infra().header(REQUEST_ID, "bad id")));
        denied(get(path).with(infra().header(TENANT_ID, "001")));
        denied(get(path).with(infra().header(TENANT_ID, "bad")));
        assertThat(output.getAll())
                .contains("reason=REQUEST_ID_MISSING", "reason=REQUEST_ID_INVALID", "reason=TENANT_HEADER_PRESENT")
                .doesNotContain("bad id");
    }

    @Test
    @DisplayName("공통 규격 3.2 infra는 API-TNT-29·30·32와 외부 경로, GET 이외의 요청을 부를 수 없다")
    @ExtendWith(OutputCaptureExtension.class)
    void rejectsOtherRequests(CapturedOutput output) throws Exception {
        denied(get("/internal/tenant/tenants/001/status").with(infra()));
        denied(get("/internal/tenant/tenants").with(infra()));
        denied(get("/internal/tenant/selectable-tenants").with(infra()));
        denied(get("/tenant/probe").with(infra()));
        // 컨테이너가 해석한 외부 경로는 원문에 내부 접두사가 있어도 차단한다.
        denied(get("/tenant/probe").with(infra()).with(request -> {
            request.setRequestURI("/internal/../tenant/probe");
            return request;
        }));
        denied(post(DEPLOY).with(infra()));
        denied(head(TEARDOWN).with(infra()));
        denied(post(VERIFICATION).with(infra()));
        denied(head(VERIFICATION).with(infra()));
        assertThat(output.getAll()).contains("reason=PATH_NOT_ALLOWED", "reason=METHOD_NOT_ALLOWED");
    }
}
