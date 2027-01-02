package com.moduta.prediction.config;

import com.moduta.prediction.application.port.ExportStoragePort;
import com.moduta.prediction.domain.export.ExportSchedule;
import com.moduta.prediction.infra.client.integration.IntegrationClient;
import com.moduta.prediction.infra.storage.S3ExportStorageAdapter;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

/** AI팀 자료 내보내기의 기준값과 부르는 상대(F-PRD-08). */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ExportProperties.class)
@ImportHttpServices(group = "integration", types = IntegrationClient.class)
public class ExportConfig {

    @Bean
    ExportSchedule exportSchedule(ExportProperties properties) {
        return new ExportSchedule(properties.deadline());
    }

    @Bean
    S3Client exportS3Client(ExportProperties properties) {
        return s3Client(properties).build();
    }

    @Bean
    ExportStoragePort exportStorage(S3Client exportS3Client, ExportProperties properties) {
        if (properties.bucket().isBlank()) {
            log.warn("내보내기 버킷 이름(moduta.prediction.export.bucket)이 없어 AI팀 자료를 올리지 못합니다");
        }
        return new S3ExportStorageAdapter(exportS3Client, properties.bucket());
    }

    /** 접근 키를 설정하지 않는다. SDK가 EKS Pod Identity의 권한을 찾아 쓴다. 기준정보를 마감 직전에 올리기 시작해도 04:00(안) 전에 끝나도록 시간을 제한한다. */
    static S3ClientBuilder s3Client(ExportProperties properties) {
        return S3Client.builder()
                .region(Region.of(properties.region()))
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(3))
                        .socketTimeout(Duration.ofSeconds(30)))
                .overrideConfiguration(override ->
                        override.apiCallAttemptTimeout(Duration.ofMinutes(2)).apiCallTimeout(Duration.ofMinutes(5)));
    }
}
