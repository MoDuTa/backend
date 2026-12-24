package com.moduta.simulator.domain.device;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StationSpaceTest {

    @Test
    @DisplayName("F-SIM-02 A1 지금 가장 적게 놓인 대여소부터, 같으면 번호순으로 한 대씩 나눈다")
    void fillsEmptiestFirst() {
        var assigned = StationSpace.distribute(
                List.of(new StationSpace("S2", 10, 0), new StationSpace("S1", 10, 2), new StationSpace("S3", 10, 0)),
                devices(5));

        assertThat(assigned.values()).containsExactly("S2", "S3", "S2", "S3", "S1");
    }

    @Test
    @DisplayName("F-SIM-02 A1 거치대 수를 넘는 자전거는 나누지 않는다")
    void stopsAtCapacity() {
        var assigned = StationSpace.distribute(
                List.of(
                        new StationSpace("S1", 2, 0),
                        new StationSpace("S2", 1, 0),
                        new StationSpace("S3", 1, 3),
                        new StationSpace("S4", 0, 0)),
                devices(5));

        assertThat(assigned).hasSize(3);
        assertThat(assigned.values()).containsExactly("S1", "S2", "S1");
    }

    @Test
    @DisplayName("F-SIM-02 A1 운영 대여소가 없으면 모두 창고에 남는다")
    void leavesAllWithoutStation() {
        assertThat(StationSpace.distribute(List.of(), devices(3))).isEmpty();
    }

    private static List<String> devices(int count) {
        return IntStream.range(0, count).mapToObj(i -> "D" + i).toList();
    }
}
