package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.ACC_MIGRATION_SOURCE_UNAVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.moduta.account.domain.PersonalData;
import com.moduta.account.infra.migration.MigrationFiles;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.outbox.OutboxProperties;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-29 이관 회원 일괄 등록. 요청 지역의 발행 설정을 사전 검사한다. */
class PrecheckMigrationTest {
    @ParameterizedTest
    @ValueSource(strings = {"first-login-completed-region-001", "withdrawal-confirmed-region-001"})
    @DisplayName("F-ACC-29 E6 서울의 두 토픽 중 하나만 있으면 대전·공용 토픽이 있어도 사전 검사를 보류한다")
    void missingRegionalTopic(String configured) {
        var topics = mock(OutboxProperties.class);
        when(topics.topics())
                .thenReturn(List.of(
                        configured,
                        "first-login-completed-region-002",
                        "withdrawal-confirmed-region-002",
                        "first-login-completed-region",
                        "withdrawal-confirmed-region"));
        var files = mock(MigrationFiles.class);
        var jdbc = mock(JdbcClient.class);
        var check = new PrecheckMigration(
                files,
                mock(Environment.class),
                topics,
                mock(PersonalData.class),
                jdbc,
                mock(BusinessNumbers.class),
                mock(TransactionTemplate.class));
        var command = new PrecheckMigration.Command(
                "ORG",
                "legacy",
                "close",
                Instant.EPOCH,
                "v1",
                "batch",
                List.of("SYS"),
                "s3://test/001/account/members/ORG/v1/B1/manifest.json");
        assertThatThrownBy(() -> check.execute("001", command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ACC_MIGRATION_SOURCE_UNAVAILABLE));
        verifyNoInteractions(files, jdbc);
    }
}
