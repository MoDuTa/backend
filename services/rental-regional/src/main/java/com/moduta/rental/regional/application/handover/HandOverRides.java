package com.moduta.rental.regional.application.handover;

import com.moduta.rental.regional.application.handover.HandoverSourceReader.Source;
import com.moduta.rental.regional.application.handover.dto.CentralVerification;
import com.moduta.rental.regional.application.handover.dto.HandOverRidesResult;
import com.moduta.rental.regional.application.handover.dto.VerificationChunk;
import com.moduta.rental.regional.application.port.HandoverPort;
import com.moduta.rental.regional.application.port.HandoverPort.HandoverSwitchedException;
import com.moduta.rental.regional.application.port.HandoverPort.PreservedCount;
import com.moduta.rental.regional.application.port.HandoverPort.RoundConfirmedException;
import com.moduta.rental.regional.application.port.StationNamePort;
import com.moduta.rental.regional.domain.rental.HandoverRide;
import com.moduta.rental.regional.domain.rental.SourceRide;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * F-RNT-34 중앙 이용 내역 반영(중앙) 철거 전 1~4단계. 상세를 중앙으로 넘기고 원본과 대조한다.
 *
 * <p>도중에 멈추면 처음부터 다시 실행한다. 중앙이 같은 번호를 합치므로 결과가 같다. 이벤트는 보내지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HandOverRides {

    /** 상세, 원본 요약, 대여소 이름을 한 번에 보내는 건수(안) */
    private static final int CHUNK_SIZE = 500;
    /** 통과하지 못했을 때 다시 넘기고 검증하는 횟수(안) */
    private static final int MAX_CORRECTIONS = 1;

    private final HandoverSourceReader reader;
    private final StationNamePort stations;
    private final HandoverPort central;

    /** @param operatorId 실행한 담당자의 계정 번호 */
    public HandOverRidesResult execute(String operatorId) {
        long endAppliedNo = reader.requireEndAppliedNo();
        Source source = reader.readAll();
        // 이름을 모두 읽은 뒤에 넘긴다. station이 답하지 않으면 이름 없이 넘긴 것이 없이 끝난다(D-RNT-230)
        StationNames stationNames = new StationNames();
        stationNames.load(reader.readStationIds());
        try {
            preserve(endAppliedNo, source.rideIds(), stationNames);
            CentralVerification verification = verify(endAppliedNo, 1, source, operatorId);
            if (!verification.isPassed() && !hasIds(verification)) {
                // 응답을 받지 못해 다시 물은 답에는 번호가 없다. 새 차수로 검증해 번호를 받는다
                verification = verify(endAppliedNo, verification.getVerifyRound() + 1, source, operatorId);
            }
            for (int i = 0; i < MAX_CORRECTIONS && !verification.isPassed(); i++) {
                Source previous = source;
                source = reader.readAll();
                preserve(endAppliedNo, rideIdsToResend(verification, previous, source), stationNames);
                verification = verify(endAppliedNo, verification.getVerifyRound() + 1, source, operatorId);
            }
            return new HandOverRidesResult(verification, stationNames.unknownIds());
        } catch (HandoverSwitchedException e) {
            return new HandOverRidesResult(null, stationNames.unknownIds());
        }
    }

    private void preserve(long endAppliedNo, List<String> rideIds, StationNames stationNames) {
        int createdCount = 0;
        int mergedCount = 0;
        int unlinkedCount = 0;
        for (List<String> chunk : chunks(rideIds).toList()) {
            List<HandoverRide> rides = reader.readDetails(chunk);
            // 작업하는 사이에 늦은 잠금 기록으로 반납 대여소가 새로 정해진 대여가 있을 수 있다
            stationNames.load(rides.stream()
                    .flatMap(ride -> Stream.of(ride.getRentStationId(), ride.getReturnStationId()))
                    .filter(Objects::nonNull)
                    .toList());
            PreservedCount count = central.preserve(endAppliedNo, rides, stationNames.names());
            createdCount += count.createdCount();
            mergedCount += count.mergedCount();
            unlinkedCount += count.unlinkedCount();
        }
        log.info(
                "상세 {}건을 넘겼습니다. 새로 만든 것 {}건, 합친 것 {}건, 회원 연결이 없는 것 {}건",
                rideIds.size(),
                createdCount,
                mergedCount,
                unlinkedCount);
    }

    /** 이미 확정한 차수면 하나씩 올려 처음 묶음부터 다시 보낸다(D-RNT-210). */
    private CentralVerification verify(long endAppliedNo, int firstRound, Source source, String operatorId) {
        for (int round = firstRound; ; round++) {
            try {
                return sendDigest(endAppliedNo, round, source, operatorId);
            } catch (RoundConfirmedException e) {
                log.info("검증 {}차는 이미 확정돼 있어 다음 차수로 보냅니다", round);
            }
        }
    }

    private CentralVerification sendDigest(long endAppliedNo, int round, Source source, String operatorId) {
        // 원본이 0건이면 빈 묶음을 한 번 보낸다
        List<List<SourceRide>> chunks = source.rides().isEmpty()
                ? List.of(List.of())
                : chunks(source.rides()).toList();
        for (int i = 0; i < chunks.size(); i++) {
            Optional<CentralVerification> verification = central.verify(VerificationChunk.builder()
                    .endAppliedNo(endAppliedNo)
                    .verifyRound(round)
                    .baseAt(source.baseAt())
                    .sourceCount(source.rides().size())
                    .rides(chunks.get(i))
                    .lastChunk(i == chunks.size() - 1)
                    .operatorId(operatorId)
                    .build());
            if (verification.isPresent()) {
                return verification.get();
            }
        }
        throw new IllegalStateException("중앙 rental이 마지막 묶음에 검증 결과를 주지 않았습니다");
    }

    private static boolean hasIds(CentralVerification verification) {
        return verification.getMissingIds() != null && verification.getMismatchIds() != null;
    }

    /**
     * 다시 넘길 대여. 누락·불일치 건과, 앞 검증에 보낸 원본과 차수가 달라진 건이다. 원본에 없는 번호는 넘길 것이 없다.
     *
     * <p>차수가 달라진 건은 중앙이 요금 이벤트로 차수만 먼저 올렸을 수 있다. 다음 검증에서는 차수가 같아 요금 이력이 빠진 것이 드러나지 않는다.
     */
    private static List<String> rideIdsToResend(CentralVerification verification, Source previous, Source source) {
        Set<String> wrongIds = new HashSet<>();
        Stream.of(verification.getMissingIds(), verification.getMismatchIds())
                .flatMap(Stream::ofNullable)
                .forEach(wrongIds::addAll);
        Set<SourceRide> sentRides = new HashSet<>(previous.rides());
        return source.rides().stream()
                .filter(ride -> wrongIds.contains(ride.rideId()) || !sentRides.contains(ride))
                .map(SourceRide::rideId)
                .toList();
    }

    private static <T> Stream<List<T>> chunks(List<T> items) {
        return IntStream.iterate(0, start -> start < items.size(), start -> start + CHUNK_SIZE)
                .mapToObj(start -> items.subList(start, Math.min(start + CHUNK_SIZE, items.size())));
    }

    /** 이번 실행에서 station에 물은 대여소와 이름. 한 번 물은 대여소는 다시 묻지 않는다. */
    private final class StationNames {

        private final Map<String, String> names = new HashMap<>();
        private final Set<String> unknownIds = new TreeSet<>();

        void load(List<String> stationIds) {
            List<String> newIds = stationIds.stream()
                    .filter(stationId -> !names.containsKey(stationId) && !unknownIds.contains(stationId))
                    .distinct()
                    .toList();
            for (List<String> chunk : chunks(newIds).toList()) {
                Map<String, String> found = stations.getNames(chunk);
                names.putAll(found);
                chunk.stream()
                        .filter(stationId -> !found.containsKey(stationId))
                        .forEach(unknownIds::add);
            }
        }

        Map<String, String> names() {
            return Map.copyOf(names);
        }

        List<String> unknownIds() {
            return List.copyOf(unknownIds);
        }
    }
}
