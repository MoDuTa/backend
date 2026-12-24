package com.moduta.rental.regional.api.device;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 명세에 둔 단말 메시지 샘플을 그대로 보낸다. simulator도 같은 샘플로 맞춘다. */
@CopyTest
@AutoConfigureMockMvc
class DeviceMessageSampleTest {

    private static final Path SAMPLES = Path.of("../../docs/rental/Rent_단말메시지_샘플.json");
    private static final String BIKE = "001-000123";
    private static final String RENTAL = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";

    @Autowired
    MockMvc mvc;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void startRental() {
        applyBikeChange.execute(CopyTestConfig.bike(BIKE, 1, "ACTIVE"));
        fixture.addRental(RENTAL, BIKE, "U1", "RIDING");
        fixture.jdbc()
                .sql("UPDATE bike_usage SET usage_status = 'RIDING', rental_id = ?")
                .param(RENTAL)
                .update();
    }

    @Test
    @DisplayName("API-RNT-11 샘플의 정상 요청을 받는다")
    void receivesEvents() throws Exception {
        acknowledgeUntil(41);

        // 샘플의 두 사건(해제 실행과 해제 결과)은 대여 확정을 구현하기 전이라 아직 확인해 주지 않는다. 샘플의 확인 순번은 43이다
        send(sample("API-RNT-11 정상"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ackSeq").value(41))
                .andExpect(jsonPath("$.data.discardedSeqs").isEmpty());
        assertThat(fixture.count("bike_last_seen WHERE lte_received_at IS NOT NULL"))
                .isOne();
    }

    @Test
    @DisplayName("API-RNT-12 샘플의 정상 요청을 받아 위치와 상태를 남기고 샘플과 같이 답한다")
    void receivesStatusReport() throws Exception {
        acknowledgeUntil(43);
        JsonNode sample = sample("API-RNT-12 정상");

        String answer = send(sample)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(CopyTestConfig.json(answer)).isEqualTo(sample.get("response").get("body"));
        assertThat(fixture.count("bike_last_seen WHERE last_latitude = 37.5668 AND last_longitude = 126.9785"
                        + " AND NOT is_locked AND battery_percent = 100"))
                .isOne();
        assertThat(fixture.count("anomaly")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"API-RNT-11 400 사건 목록 누락", "API-RNT-11 401 메시지 서명 틀림", "API-RNT-11 404 등록되지 않은 자전거"})
    @DisplayName("API-RNT-11 샘플의 틀린 요청에 샘플과 같은 상태·코드·문구로 답하고, 서명과 자전거 번호 오류는 이상 건을 남긴다")
    void rejects(String name) throws Exception {
        JsonNode sample = sample(name);
        JsonNode expected = sample.get("response");
        int httpStatus = expected.get("status").asInt();

        send(sample)
                .andExpect(status().is(httpStatus))
                .andExpect(jsonPath("$.code")
                        .value(expected.get("body").get("code").asString()))
                .andExpect(jsonPath("$.message")
                        .value(expected.get("body").get("message").asString()))
                .andExpect(jsonPath("$.requestId").isNotEmpty());

        assertThat(fixture.count("anomaly")).isEqualTo(httpStatus == 400 ? 0 : 1);
        assertThat(fixture.count("device_cursor")).isZero();
    }

    private void acknowledgeUntil(long ackSeq) {
        fixture.jdbc()
                .sql("INSERT INTO device_cursor (device_key, bike_no, ack_seq) VALUES (?, ?, ?)")
                .param(Base64.getDecoder().decode(KEY))
                .param(BIKE)
                .param(ackSeq)
                .update();
    }

    private ResultActions send(JsonNode sample) throws Exception {
        JsonNode request = sample.get("request");
        return mvc.perform(post(request.get("path").asString())
                .with(TrustedRequests.fromGateway().tenant(TestNumbers.SEOUL))
                .contentType(MediaType.APPLICATION_JSON)
                .content(request.get("body").toString()));
    }

    private static JsonNode sample(String name) throws IOException {
        return new JsonMapper()
                .readTree(Files.readAllBytes(SAMPLES))
                .get("messages")
                .valueStream()
                .filter(message -> message.get("name").asString().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
