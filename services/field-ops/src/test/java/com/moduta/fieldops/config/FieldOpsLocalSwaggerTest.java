package com.moduta.fieldops.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.testsupport.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** 로컬 프로필에서 Swagger UI 문서와 시험용 헤더 파라미터가 정상 노출되는지 검증한다. */
@IntegrationTest
@SpringBootTest(
        properties = {
            "springdoc.api-docs.enabled=true",
            "springdoc.swagger-ui.enabled=true",
            "moduta.local.ports.field-ops.region-001=8341"
        })
@ActiveProfiles("local")
@AutoConfigureMockMvc
class FieldOpsLocalSwaggerTest {
    @Autowired
    MockMvc mvc;

    @Test
    @DisplayName("로컬 프로필: /v3/api-docs가 내부 인증 없이 열리고 F-FOP-05·F-FOP-13 경로와 로컬 헤더가 포함된다")
    void localOpenApiIncludesDriverAndOperationStatusEndpointsWithHeaders() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/driver/field-ops/home'].get.parameters[?(@.name=='X-User-Role')]")
                        .isNotEmpty())
                .andExpect(jsonPath("$.paths['/driver/field-ops/sessions/start'].post")
                        .exists())
                .andExpect(jsonPath("$.paths['/driver/field-ops/sessions/end'].post")
                        .exists())
                .andExpect(jsonPath(
                                "$.paths['/internal/field-ops/operation-status'].get.parameters[?(@.name=='X-Internal-Service')]")
                        .isNotEmpty());
    }
}
