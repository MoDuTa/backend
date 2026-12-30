package com.moduta.rental.regional.application.handover;

import static com.moduta.rental.regional.application.handover.HandoverFixture.END_APPLIED_NO;
import static com.moduta.rental.regional.application.handover.HandoverFixture.OPERATOR;
import static com.moduta.rental.regional.application.handover.HandoverFixture.USER;
import static com.moduta.rental.regional.application.handover.HandoverFixture.rideId;
import static com.moduta.rental.regional.application.handover.HandoverFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig;
import com.moduta.rental.regional.application.handover.dto.CentralVerification;
import com.moduta.rental.regional.application.handover.dto.HandOverRidesResult;
import com.moduta.rental.regional.application.handover.dto.HandoverSwitch;
import com.moduta.rental.regional.application.handover.dto.SwitchHandoverCommand;
import com.moduta.rental.regional.application.handover.dto.SwitchHandoverCommand.Action;
import com.moduta.rental.regional.application.handover.dto.VerificationChunk;
import com.moduta.rental.regional.application.port.HandoverPort;
import com.moduta.rental.regional.application.port.HandoverPort.HandoverSwitchedException;
import com.moduta.rental.regional.application.port.HandoverPort.PreservedCount;
import com.moduta.rental.regional.application.port.HandoverPort.RoundConfirmedException;
import com.moduta.rental.regional.application.port.StationNamePort;
import com.moduta.rental.regional.domain.rental.HandoverRide;
import com.moduta.rental.regional.domain.rental.SourceRide;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@IntegrationTest
@SpringBootTest
@Import(CopyTestConfig.class)
@ExtendWith(CopyTestConfig.ClockReset.class)
class HandOverRidesTest {

    @Autowired
    HandOverRides handOverRides;

    @Autowired
    SwitchHandover switchHandover;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    HandoverPort central;

    @MockitoBean
    StationNamePort stations;

    /** 중앙에 넘긴 묶음 */
    private final List<List<HandoverRide>> preserved = new ArrayList<>();
    /** 중앙에 보낸 원본 요약 */
    private final List<VerificationChunk> chunks = new ArrayList<>();

    private HandoverFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new HandoverFixture(jdbc);
        when(stations.getNames(anyList())).thenAnswer(call -> {
            List<String> stationIds = call.getArgument(0);
            return stationIds.stream().collect(Collectors.toMap(Function.identity(), stationId -> stationId + " 이름"));
        });
        doAnswer(call -> {
                    List<HandoverRide> rides = call.getArgument(1);
                    preserved.add(rides);
                    return new PreservedCount(rides.size(), 0, 0);
                })
                .when(central)
                .preserve(anyLong(), anyList(), anyMap());
        answerVerification(chunk -> passed(chunk));
    }

    @Test
    @DisplayName("F-RNT-34 철거 전 2단계 대여와 이관 대여의 상세를 원본 그대로 넘기고 보존 만료는 원본의 기간으로 정한다")
    void handsOverDetails() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addEnded(1, USER);
        fixture.addFee(1, 1, 1000, "SUPERSEDED");
        fixture.addFee(1, 2, 500, "APPLIED");
        fixture.addReport(1, "001-REPORT");
        fixture.addEnded(2, null);
        fixture.addMigrated(3, USER);

        HandOverRidesResult result = handOverRides.execute(OPERATOR);

        assertThat(result.verification().isPassed()).isTrue();
        assertThat(result.unknownStationIds()).isEmpty();
        verify(stations).getNames(List.of("001-S1", "001-S2", "001-S3"));
        verify(central)
                .preserve(
                        eq(END_APPLIED_NO),
                        anyList(),
                        eq(Map.of("001-S1", "001-S1 이름", "001-S2", "001-S2 이름", "001-S3", "001-S3 이름")));
        List<HandoverRide> rides = preserved.getFirst();
        assertThat(rides).extracting(HandoverRide::getRideId).containsExactly(rideId(1), rideId(2), rideId(3));
        assertThat(rides.getFirst()).satisfies(ride -> {
            assertThat(ride.getUserId()).isEqualTo(USER);
            assertThat(ride.getDueAt()).isAtSameInstantAs(time("2026-12-19T15:00:00"));
            assertThat(ride.getEndedAt()).isAtSameInstantAs(time("2026-12-19T15:20:00"));
            assertThat(ride.getReturnStationId()).isEqualTo("001-S2");
            assertThat(ride.getLateReturn()).isTrue();
            assertThat(ride.getFeeRevision()).isEqualTo(2);
            assertThat(ride.getFeeAmount()).isEqualTo(500);
            assertThat(ride.getLegacyFeeUnit()).isNull();
            assertThat(ride.getFees()).extracting(fee -> fee.billingResult()).containsExactly("SUPERSEDED", "APPLIED");
            assertThat(ride.getReports())
                    .singleElement()
                    .satisfies(report -> assertThat(report.resolution()).isEqualTo("RETURN_FIX"));
            assertThat(ride.retainUntil()).isAtSameInstantAs(time("2031-12-19T15:20:00"));
        });
        assertThat(rides.get(1)).satisfies(ride -> {
            assertThat(ride.getUserId()).isNull();
            assertThat(ride.getFeeRevision()).isZero();
            assertThat(ride.getFeeAmount()).isNull();
            assertThat(ride.getFees()).isEmpty();
            assertThat(ride.getReports()).isEmpty();
        });
        assertThat(rides.get(2)).satisfies(ride -> {
            assertThat(ride.getDueAt()).isNull();
            assertThat(ride.getLateReturn()).isNull();
            assertThat(ride.getFeeRevision()).isZero();
            assertThat(ride.getFeeAmount()).isEqualTo(1500);
            assertThat(ride.getLegacyFeeUnit()).isEqualTo("KRW");
            assertThat(ride.retainUntil()).isAtSameInstantAs(time("2031-12-01T09:00:00"));
        });
        assertThat(chunks).singleElement().satisfies(chunk -> {
            assertThat(chunk.getEndAppliedNo()).isEqualTo(END_APPLIED_NO);
            assertThat(chunk.getVerifyRound()).isOne();
            assertThat(chunk.getBaseAt()).isAtSameInstantAs(CopyTestConfig.START);
            assertThat(chunk.getSourceCount()).isEqualTo(3);
            assertThat(chunk.getRides())
                    .containsExactly(
                            new SourceRide(rideId(1), 2), new SourceRide(rideId(2), 0), new SourceRide(rideId(3), 0));
            assertThat(chunk.isLastChunk()).isTrue();
            assertThat(chunk.getOperatorId()).isEqualTo(OPERATOR);
        });
    }

    @Test
    @DisplayName("이슈 435 대여 종료, 요금 확정, 이관 대여 이벤트를 다시 보내지 않고 원본도 바꾸지 않는다")
    void sendsNoEvent() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addEnded(1, USER);
        fixture.addMigrated(2, USER);
        List<Map<String, Object>> before =
                jdbc.sql("SELECT * FROM rental").query().listOfRows();

        handOverRides.execute(OPERATOR);

        assertThat(fixture.count("outbox_event")).isZero();
        assertThat(jdbc.sql("SELECT * FROM rental").query().listOfRows()).isEqualTo(before);
    }

    @Test
    @DisplayName("F-RNT-34 철거 전 1단계 운영 종료나 정리 완료를 사본에서 확인하지 못하면 중앙을 부르지 않는다")
    void requiresEndAndCleanup() {
        fixture.addEnded(1, USER);
        assertRefused("운영 종료가 아니어서");

        fixture.saveTenant("PAUSED", null);
        assertRefused("운영 종료가 아니어서");

        jdbc.sql("DELETE FROM tenant_snapshot").update();
        fixture.saveTenant("ENDED", null);
        assertRefused("정리 완료 시각을 아직 받지 않아");
        assertThatIllegalStateException()
                .isThrownBy(() -> switchHandover.execute(new SwitchHandoverCommand(Action.SWITCH, 1, OPERATOR)));
        verifyNoInteractions(central);
    }

    @Test
    @DisplayName("D-RNT-229 끝나지 않은 대여가 남아 있으면 그 수를 알리고 넘기지 않는다")
    void refusesOpenRentals() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addEnded(1, USER);
        fixture.addRiding(2);

        assertRefused("끝나지 않은 대여가 1건");
        verifyNoInteractions(central);
    }

    @Test
    @DisplayName("F-RNT-34 철거 전 2단계 이용 내역이 0건이면 상세를 넘기지 않고 빈 요약으로 검증한다")
    void verifiesWithoutRides() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");

        assertThat(handOverRides.execute(OPERATOR).verification().isPassed()).isTrue();

        verify(central, never()).preserve(anyLong(), anyList(), anyMap());
        verifyNoInteractions(stations);
        assertThat(chunks).singleElement().satisfies(chunk -> {
            assertThat(chunk.getSourceCount()).isZero();
            assertThat(chunk.getRides()).isEmpty();
            assertThat(chunk.isLastChunk()).isTrue();
        });
    }

    @Test
    @DisplayName("D-RNT-208 상세와 요약을 500건(안)씩 나누고, 요약의 마지막 묶음에만 표시한다. 중앙을 부를 때 트랜잭션이 없다")
    void sendsInChunks() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addManyEnded(1001);
        List<Boolean> transactions = new ArrayList<>();
        answerVerification(chunk -> {
            transactions.add(TransactionSynchronizationManager.isActualTransactionActive());
            return chunk.isLastChunk() ? passed(chunk) : null;
        });

        handOverRides.execute(OPERATOR);

        assertThat(preserved).extracting(List::size).containsExactly(500, 500, 1);
        assertThat(chunks).extracting(chunk -> chunk.getRides().size()).containsExactly(500, 500, 1);
        assertThat(chunks).extracting(VerificationChunk::isLastChunk).containsExactly(false, false, true);
        assertThat(chunks).extracting(VerificationChunk::getSourceCount).containsOnly(1001);
        assertThat(chunks)
                .extracting(VerificationChunk::getBaseAt)
                .containsOnly(chunks.getFirst().getBaseAt());
        assertThat(transactions).containsOnly(false);
    }

    @Test
    @DisplayName("D-RNT-210 이미 확정한 차수면 하나씩 올려 처음 묶음부터 다시 보낸다")
    void raisesConfirmedRound() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addManyEnded(501);
        answerVerification(chunk -> {
            if (chunk.getVerifyRound() < 3) {
                throw new RoundConfirmedException(new IllegalStateException());
            }
            return chunk.isLastChunk() ? passed(chunk) : null;
        });

        assertThat(handOverRides.execute(OPERATOR).verification().getVerifyRound())
                .isEqualTo(3);

        assertThat(chunks).extracting(VerificationChunk::getVerifyRound).containsExactly(1, 2, 3, 3);
    }

    @Test
    @DisplayName("D-RNT-229 통과하지 못하면 원본을 다시 읽어 누락·불일치 건만 넘기고 다음 차수로 한 번(안) 더 검증한다")
    void correctsOnce() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addEnded(1, USER);
        fixture.addEnded(2, USER);
        fixture.addEnded(3, USER);
        answerVerification(chunk -> {
            if (chunk.getVerifyRound() > 1) {
                return passed(chunk);
            }
            // 검증하는 사이에 원본의 차수가 올랐다
            fixture.addFee(3, 1, 1000, null);
            return failed(chunk, List.of(rideId(1)), List.of(rideId(3), rideId(9)));
        });

        HandOverRidesResult result = handOverRides.execute(OPERATOR);

        assertThat(result.verification().isPassed()).isTrue();
        assertThat(result.verification().getVerifyRound()).isEqualTo(2);
        assertThat(preserved).hasSize(2);
        assertThat(preserved.get(1)).extracting(HandoverRide::getRideId).containsExactly(rideId(1), rideId(3));
        assertThat(preserved.get(1)).extracting(HandoverRide::getFeeRevision).containsExactly(0, 1);
        assertThat(chunks.get(1).getRides()).contains(new SourceRide(rideId(3), 1));
    }

    @Test
    @DisplayName("D-RNT-229 원본을 다시 읽은 사이에 차수가 오른 대여는 누락·불일치로 받지 않았어도 다시 넘긴다")
    void resendsChangedRides() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addEnded(1, USER);
        fixture.addEnded(2, USER);
        fixture.addEnded(3, USER);
        answerVerification(chunk -> {
            if (chunk.getVerifyRound() > 1) {
                return passed(chunk);
            }
            // 중앙은 요금 이벤트로 2번의 차수를 먼저 올렸다. 다음 검증에서 차수는 같지만 요금 이력은 비어 있다
            fixture.addFee(2, 1, 1000, null);
            return failed(chunk, List.of(rideId(1)), List.of());
        });

        assertThat(handOverRides.execute(OPERATOR).verification().isPassed()).isTrue();

        assertThat(preserved).hasSize(2);
        assertThat(preserved.get(1)).extracting(HandoverRide::getRideId).containsExactly(rideId(1), rideId(2));
        assertThat(preserved.get(1).get(1).getFees()).hasSize(1);
    }

    @Test
    @DisplayName("D-RNT-229 다시 넘겨도 통과하지 못하면 더 되풀이하지 않고 마지막 결과를 돌려준다")
    void stopsAfterCorrection() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addEnded(1, USER);
        answerVerification(chunk -> failed(chunk, List.of(), List.of(rideId(9))));

        CentralVerification verification = handOverRides.execute(OPERATOR).verification();

        assertThat(verification.isPassed()).isFalse();
        assertThat(verification.getVerifyRound()).isEqualTo(2);
        assertThat(verification.getMismatchIds()).containsExactly(rideId(9));
        // 원본에 없는 번호는 넘길 것이 없다
        assertThat(preserved).hasSize(1);
    }

    @Test
    @DisplayName("API-RNT-53 다시 물어 번호 목록이 없으면 먼저 새 차수로 검증해 번호를 받는다")
    void asksIdsAgain() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addEnded(1, USER);
        answerVerification(chunk -> switch (chunk.getVerifyRound()) {
            case 1 -> failed(chunk, null, null);
            case 2 -> failed(chunk, List.of(rideId(1)), List.of());
            default -> passed(chunk);
        });

        assertThat(handOverRides.execute(OPERATOR).verification().getVerifyRound())
                .isEqualTo(3);

        assertThat(preserved).hasSize(2);
    }

    @Test
    @DisplayName("D-RNT-210 이미 조회를 전환한 지자체면 더 보내지 않고 검증 결과 없이 끝낸다")
    void stopsWhenSwitched() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addEnded(1, USER);
        doAnswer(call -> {
                    throw new HandoverSwitchedException(new IllegalStateException());
                })
                .when(central)
                .preserve(anyLong(), anyList(), anyMap());

        assertThat(handOverRides.execute(OPERATOR).verification()).isNull();
        assertThat(chunks).isEmpty();
    }

    @Test
    @DisplayName("D-RNT-230 station에 없는 대여소는 이름 없이 넘기고 번호를 돌려준다")
    void reportsUnknownStations() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addEnded(1, USER);
        when(stations.getNames(anyList())).thenReturn(Map.of("001-S1", "시청역"));

        assertThat(handOverRides.execute(OPERATOR).unknownStationIds()).containsExactly("001-S2");

        verify(central).preserve(anyLong(), anyList(), eq(Map.of("001-S1", "시청역")));
    }

    @Test
    @DisplayName("D-RNT-230 작업하는 사이에 반납 대여소가 새로 정해지면 그 상세를 넘기기 전에 이름을 읽고, 없는 대여소면 번호를 돌려준다")
    void readsNamesOfLateReturnStations() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addEnded(1, USER);
        fixture.addEnded(2, USER);
        when(stations.getNames(anyList())).thenAnswer(call -> {
            List<String> stationIds = call.getArgument(0);
            return stationIds.stream()
                    .filter(stationId -> !stationId.equals("001-S9"))
                    .collect(Collectors.toMap(Function.identity(), stationId -> stationId + " 이름"));
        });
        answerVerification(chunk -> {
            if (chunk.getVerifyRound() > 1) {
                return passed(chunk);
            }
            fixture.moveReturn(1, "001-S8");
            fixture.moveReturn(2, "001-S9");
            return failed(chunk, List.of(), List.of(rideId(1), rideId(2)));
        });

        assertThat(handOverRides.execute(OPERATOR).unknownStationIds()).containsExactly("001-S9");

        verify(stations).getNames(List.of("001-S1", "001-S2"));
        verify(stations).getNames(List.of("001-S8", "001-S9"));
        verify(central)
                .preserve(
                        anyLong(),
                        anyList(),
                        eq(Map.of("001-S1", "001-S1 이름", "001-S2", "001-S2 이름", "001-S8", "001-S8 이름")));
    }

    @Test
    @DisplayName("D-RNT-230 station이 답하지 않으면 하나도 넘기지 않고 실패로 끝낸다")
    void failsWithoutStation() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addEnded(1, USER);
        when(stations.getNames(anyList())).thenThrow(RemoteCallException.noResponse("station", new IOException()));

        assertThatThrownBy(() -> handOverRides.execute(OPERATOR)).isInstanceOf(RemoteCallException.class);
        verifyNoInteractions(central);
    }

    @Test
    @DisplayName("D-RNT-229 도중에 실패한 뒤 다시 실행하면 처음부터 모두 다시 넘긴다")
    void restartsFromBeginning() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        fixture.addManyEnded(501);
        answerVerification(chunk -> {
            throw RemoteCallException.noResponse("rental-central", new IOException());
        });
        assertThatThrownBy(() -> handOverRides.execute(OPERATOR)).isInstanceOf(RemoteCallException.class);

        answerVerification(chunk -> chunk.isLastChunk() ? passed(chunk) : null);

        assertThat(handOverRides.execute(OPERATOR).verification().isPassed()).isTrue();
        assertThat(preserved).extracting(List::size).containsExactly(500, 1, 500, 1);
    }

    @Test
    @DisplayName("F-RNT-34 철거 전 5단계 조회 전환에는 사본의 종료 적용 번호와 담당자가 넣은 차수를 보낸다")
    void switches() {
        fixture.saveTenant("ENDED", "2026-12-23T10:00:00");
        SwitchHandoverCommand command = new SwitchHandoverCommand(Action.SWITCH, 3, OPERATOR);
        HandoverSwitch switched = new HandoverSwitch(true, OffsetDateTime.now(), null);
        when(central.switchHandover(END_APPLIED_NO, command)).thenReturn(switched);

        assertThat(switchHandover.execute(command)).isEqualTo(switched);
    }

    private void assertRefused(String message) {
        assertThatIllegalStateException()
                .isThrownBy(() -> handOverRides.execute(OPERATOR))
                .withMessageContaining(message);
    }

    private void answerVerification(Function<VerificationChunk, @Nullable CentralVerification> answer) {
        doAnswer(call -> {
                    VerificationChunk chunk = call.getArgument(0);
                    chunks.add(chunk);
                    return Optional.ofNullable(answer.apply(chunk));
                })
                .when(central)
                .verify(any());
    }

    private static CentralVerification passed(VerificationChunk chunk) {
        return verification(chunk)
                .passed(true)
                .missingIds(List.of())
                .mismatchIds(List.of())
                .build();
    }

    private static CentralVerification failed(
            VerificationChunk chunk, @Nullable List<String> missingIds, @Nullable List<String> mismatchIds) {
        return verification(chunk)
                .missingIds(missingIds)
                .mismatchIds(mismatchIds)
                .build();
    }

    private static CentralVerification.CentralVerificationBuilder verification(VerificationChunk chunk) {
        return CentralVerification.builder()
                .verifyRound(chunk.getVerifyRound())
                .sourceCount(chunk.getSourceCount())
                .failedRoles(List.of());
    }
}
