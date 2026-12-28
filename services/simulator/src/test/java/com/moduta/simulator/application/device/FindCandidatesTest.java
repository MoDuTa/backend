package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import com.moduta.simulator.application.device.dto.CandidateResult;
import com.moduta.simulator.domain.device.CandidateIds;
import com.moduta.simulator.domain.device.CandidateIds.Candidate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class FindCandidatesTest {

    @Autowired
    FindCandidates findCandidates;

    @Autowired
    CandidateIds candidateIds;

    @Autowired
    DeviceFixture fixture;

    @Test
    @DisplayName("F-SIM-06 연결된 가상 단말 하나를 후보로 보여 주고 단말의 상태를 바꾸지 않는다")
    void findsLinkedDevice() {
        String deviceId = fixture.linked("001-000123");
        var before = fixture.device(deviceId);

        List<CandidateResult> candidates = findCandidates.execute("001-000123");

        assertThat(candidates)
                .extracting(CandidateResult::getRssi, CandidateResult::getOrder)
                .containsExactly(tuple(-60, 1));
        assertThat(decode(candidates.getFirst())).isEqualTo(new Candidate(deviceId, false));
        assertThat(fixture.device(deviceId)).usingRecursiveComparison().isEqualTo(before);
    }

    @Test
    @DisplayName("F-SIM-06 E1 연결된 가상 단말이 없는 자전거면 빈 목록이다")
    void findsNothing() {
        fixture.linked("001-000123");

        assertThat(findCandidates.execute("001-000124")).isEmpty();
    }

    @Test
    @DisplayName("F-SIM-06 3단계 가짜 후보 재현이면 가짜 후보를 앞에 하나 더 보여 주고 신호 세기는 같다")
    void addsFakeCandidateFirst() {
        String deviceId = fixture.linked("001-000123");
        fixture.turnOn("DEVICE", deviceId, "FAKE_CANDIDATE");

        List<CandidateResult> candidates = findCandidates.execute("001-000123");

        assertThat(candidates)
                .extracting(this::decode, CandidateResult::getRssi, CandidateResult::getOrder)
                .containsExactly(
                        tuple(new Candidate(deviceId, true), -60, 1), tuple(new Candidate(deviceId, false), -60, 2));
    }

    private Candidate decode(CandidateResult candidate) {
        return candidateIds.decode(candidate.getCandidateId());
    }
}
