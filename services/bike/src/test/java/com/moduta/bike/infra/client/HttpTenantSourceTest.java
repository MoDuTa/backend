package com.moduta.bike.infra.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.moduta.bike.domain.BikeError;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.RemoteCallException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** F-BIK-01 E2·E3 Tenant 명시적 거절과 호출 실패를 구분한다. */
class HttpTenantSourceTest {
    @ParameterizedTest
    @CsvSource({
        "404,TNT_TENANT_NOT_FOUND,BIK_REGISTRATION_BLOCKED",
        "403,TNT_TENANT_SCOPE_DENIED,BIK_ACCESS_DENIED",
        "403,TNT_CALLER_DENIED,BIK_TENANT_UNAVAILABLE",
        "404,UNKNOWN,BIK_TENANT_UNAVAILABLE",
        "503,TNT_TENANT_NOT_FOUND,BIK_TENANT_UNAVAILABLE",
        "503,TNT_SOURCE_UNAVAILABLE,BIK_TENANT_UNAVAILABLE",
        "0,NO_RESPONSE,BIK_TENANT_UNAVAILABLE"
    })
    @DisplayName("F-BIK-01 E2·E3 Tenant 상태와 업무 코드가 모두 맞아야 명시적 거절이다")
    void translates(int status, String code, BikeError expected) {
        var client = mock(TenantHttpClient.class);
        var source = new HttpTenantSource(client, DeploymentNames.region("bike", new TenantId("001")));
        when(client.status("001"))
                .thenThrow(
                        status == 0
                                ? RemoteCallException.noResponse("tenant", new java.io.IOException())
                                : RemoteCallException.error("tenant", status, code));
        assertThatThrownBy(source::status)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
        verify(client).status("001");
    }
}
