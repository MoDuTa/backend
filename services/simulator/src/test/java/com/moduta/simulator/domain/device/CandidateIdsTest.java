package com.moduta.simulator.domain.device;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.simulator.domain.device.CandidateIds.Candidate;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CandidateIdsTest {

    private static final String DEVICE_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632001";

    private final CandidateIds ids = idsWith(0);

    @Test
    @DisplayName("API-SIM-12 후보 번호는 64자 이하이고, 진짜와 가짜의 길이와 모양이 같아 번호로 가릴 수 없다")
    void hidesFakeFlag() {
        String real = ids.encode(DEVICE_ID, false);
        String fake = ids.encode(DEVICE_ID, true);

        assertThat(real).hasSameSizeAs(fake).hasSizeLessThanOrEqualTo(64);
        assertThat(real).startsWith("c_").doesNotContain(DEVICE_ID);
        assertThat(ids.decode(real)).isEqualTo(new Candidate(DEVICE_ID, false));
        assertThat(ids.decode(fake)).isEqualTo(new Candidate(DEVICE_ID, true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "c_", "c_AAAA", "c_5f1d0c8a7b2e4d0f9a3b6c1e2d4f7a90", "c_한글", DEVICE_ID})
    @DisplayName("API-SIM-13 우리가 주지 않은 후보 번호는 없는 후보다")
    void ignoresUnknownId(String candidateId) {
        assertThat(ids.decode(candidateId)).isNull();
    }

    @Test
    @DisplayName("API-SIM-12 한 글자를 바꾸거나 배포 비밀값을 바꾸면 없는 후보다")
    void ignoresTamperedId() {
        String id = ids.encode(DEVICE_ID, true);
        String tampered = id.substring(0, 10) + (id.charAt(10) == 'A' ? 'B' : 'A') + id.substring(11);

        assertThat(ids.decode(tampered)).isNull();
        assertThat(idsWith(1).decode(id)).isNull();
    }

    private static CandidateIds idsWith(int first) {
        return new CandidateIds(new DeviceSecretCipher(
                "v1", Map.of("v1", Base64.getEncoder().encodeToString(TestRental.sequence(first)))));
    }
}
