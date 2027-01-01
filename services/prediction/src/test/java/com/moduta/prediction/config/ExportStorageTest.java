package com.moduta.prediction.config;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.prediction.infra.storage.S3ExportStorageAdapter;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** 내보내기 버킷에 올리기. S3의 응답만 흉내 낸다. */
class ExportStorageTest {

    private static final String KEY = "stations/001/2026-12-29.csv";

    @RegisterExtension
    static final WireMockExtension S3 = WireMockExtension.newInstance().build();

    @TempDir
    Path folder;

    private Path file;

    @BeforeEach
    void writeFile() throws IOException {
        file = Files.writeString(folder.resolve("a.csv"), "stationId\n001-가\n");
    }

    private static S3ExportStorageAdapter storage(String bucket) {
        S3Client client = ExportConfig.s3Client(new ExportProperties(LocalTime.of(3, 50), bucket, "ap-northeast-2"))
                .endpointOverride(URI.create(S3.baseUrl()))
                .forcePathStyle(true)
                .credentialsProvider(AnonymousCredentialsProvider.create())
                .build();
        return new S3ExportStorageAdapter(client, bucket);
    }

    @Test
    @DisplayName("F-PRD-08 4단계 버킷의 정한 이름으로 파일을 올린다")
    void uploads() {
        S3.stubFor(put(anyUrl()).willReturn(ok()));

        storage("export").upload(KEY, file);

        S3.verify(putRequestedFor(urlPathEqualTo("/export/" + KEY))
                .withHeader("Content-Type", equalTo("text/csv; charset=utf-8"))
                .withRequestBody(containing("stationId\n001-가\n")));
    }

    @Test
    @DisplayName("F-PRD-08 E1 잠깐의 오류는 다시 올리고, 거절하면 예외로 알린다")
    void failsWhenRejected() {
        S3.stubFor(put(anyUrl())
                .inScenario("잠깐의 오류")
                .whenScenarioStateIs("Started")
                .willSetStateTo("복구")
                .willReturn(aResponse().withStatus(503)));
        S3.stubFor(put(anyUrl()).inScenario("잠깐의 오류").whenScenarioStateIs("복구").willReturn(ok()));
        assertThatCode(() -> storage("export").upload(KEY, file)).doesNotThrowAnyException();

        S3.stubFor(put(anyUrl()).willReturn(aResponse().withStatus(403)));
        assertThatThrownBy(() -> storage("export").upload(KEY, file)).isInstanceOf(S3Exception.class);
    }

    @Test
    @DisplayName("F-PRD-08 E1 버킷 이름을 넣지 않았으면 부르지 않고 실패한다")
    void failsWithoutBucket() {
        assertThatIllegalStateException().isThrownBy(() -> storage("").upload(KEY, file));
        S3.verify(0, putRequestedFor(anyUrl()));
    }
}
