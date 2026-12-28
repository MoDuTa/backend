package com.moduta.fieldops.config;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.web.user.CurrentUser;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.RequestMapping;

/** 로컬 프로필에서만 Swagger UI 시험용 신뢰 헤더 입력란을 자동 구성한다. */
@Configuration(proxyBeanMethods = false)
@Profile("local")
class FieldOpsLocalSwaggerConfiguration {
    static {
        SpringDocUtils.getConfig().addRequestWrapperToIgnore(CurrentUser.class);
    }

    @Bean
    OpenAPI fieldOpsLocalOpenApi(DeploymentNames names) {
        String tenantId = names.tenantId().map(t -> t.value()).orElse("001");
        return new OpenAPI()
                .info(new Info()
                        .title("MoDuTa Field-Ops API (Local · Region " + tenantId + ")")
                        .description("로컬 확인용 Swagger UI입니다. 각 API의 기본 로컬 헤더 값이 미리 채워져 있어 바로 실행할 수 있습니다.")
                        .version("local"));
    }

    @Bean
    OperationCustomizer fieldOpsLocalHeaders(DeploymentNames names) {
        String tenantId = names.tenantId().map(t -> t.value()).orElse("001");
        return (operation, handlerMethod) -> {
            String basePath = basePath(handlerMethod.getBeanType());
            if (basePath.startsWith("/internal/")) {
                operation.addParametersItem(header(ModutaHeaders.INTERNAL_SERVICE, "prediction", "호출 서비스명"));
                operation.addParametersItem(
                        header(ModutaHeaders.INTERNAL_TOKEN, "local-prediction-" + tenantId, "로컬 내부 토큰"));
                operation.addParametersItem(header(ModutaHeaders.TENANT_ID, tenantId, "대상 지자체 번호"));
            } else if (basePath.startsWith("/driver/")) {
                operation.addParametersItem(header(ModutaHeaders.INTERNAL_SERVICE, "gateway", "게이트웨이 호출자"));
                operation.addParametersItem(
                        header(ModutaHeaders.INTERNAL_TOKEN, "local-gateway-central", "로컬 게이트웨이 토큰"));
                operation.addParametersItem(header(ModutaHeaders.TENANT_ID, tenantId, "대상 지자체 번호"));
                operation.addParametersItem(
                        header(ModutaHeaders.USER_ID, "0193d4e7-1da0-7fa4-a501-f4c7b1632061", "배송기사 계정 번호"));
                operation.addParametersItem(header(ModutaHeaders.USER_ROLE, "DRIVER", "사용자 역할"));
                operation.addParametersItem(header(ModutaHeaders.USER_TENANT_ID, tenantId, "기사 소속 지자체 번호"));
            } else if (basePath.startsWith("/admin/")) {
                operation.addParametersItem(header(ModutaHeaders.INTERNAL_SERVICE, "gateway", "게이트웨이 호출자"));
                operation.addParametersItem(
                        header(ModutaHeaders.INTERNAL_TOKEN, "local-gateway-central", "로컬 게이트웨이 토큰"));
                operation.addParametersItem(header(ModutaHeaders.TENANT_ID, tenantId, "대상 지자체 번호"));
                operation.addParametersItem(
                        header(ModutaHeaders.USER_ID, "0193d4e7-1da0-7fa4-a501-f4c7b1632053", "지자체 관리자 계정 번호"));
                operation.addParametersItem(header(ModutaHeaders.USER_ROLE, "TENANT_MASTER", "사용자 역할"));
                operation.addParametersItem(header(ModutaHeaders.USER_TENANT_ID, tenantId, "관리자 소속 지자체 번호"));
            }
            return operation;
        };
    }

    private static String basePath(Class<?> controllerType) {
        RequestMapping mapping = controllerType.getAnnotation(RequestMapping.class);
        if (mapping == null || mapping.value().length == 0) {
            return "";
        }
        return mapping.value()[0];
    }

    private static Parameter header(String name, String defaultValue, String description) {
        return new Parameter()
                .in("header")
                .name(name)
                .required(true)
                .description(description)
                .schema(new StringSchema()._default(defaultValue));
    }
}
