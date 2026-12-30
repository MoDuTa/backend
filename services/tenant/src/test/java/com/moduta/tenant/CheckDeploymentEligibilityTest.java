package com.moduta.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.tenant.application.tenant.CheckDeploymentEligibility;
import com.moduta.tenant.domain.TenantError;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

class CheckDeploymentEligibilityTest {
    @Test
    @DisplayName("API-TNT-33 DB 연결을 얻지 못하면 재시도 없이 원본 조회 실패로 답한다")
    void connectionFailure() throws SQLException {
        var source = mock(DataSource.class);
        when(source.getConnection()).thenThrow(new SQLException("unavailable"));
        var eligibility = new CheckDeploymentEligibility(JdbcClient.create(source));
        assertThatThrownBy(() -> eligibility.execute("001", "job-a"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(TenantError.TNT_SOURCE_UNAVAILABLE));
        verify(source).getConnection();
    }
}
