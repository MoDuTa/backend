package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.application.handover.dto.CentralVerification;
import com.moduta.rental.regional.application.handover.dto.HandoverSwitch;
import com.moduta.rental.regional.application.handover.dto.SwitchHandoverCommand;
import com.moduta.rental.regional.application.handover.dto.VerificationChunk;
import com.moduta.rental.regional.domain.rental.HandoverRide;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 철거 전에 중앙 rental로 넘기는 상세와 인수 검증(API-RNT-52~54). 응답이 없거나 5xx면 같은 요청을 간격을 두고 다시 보낸다. */
public interface HandoverPort {

    /**
     * 상세 한 묶음을 넘긴다.
     *
     * @param stationNames 대여소 번호마다의 이름. 없는 대여소는 이름 없이 넘긴다
     * @throws HandoverSwitchedException 이미 조회를 전환했을 때
     */
    PreservedCount preserve(long endAppliedNo, List<HandoverRide> rides, Map<String, String> stationNames);

    /**
     * 원본 요약 한 묶음을 보낸다. 마지막 묶음이 아니어서 아직 결과가 없으면 비어 있다.
     *
     * @throws RoundConfirmedException 그 차수를 다른 원본으로 이미 확정했을 때
     * @throws HandoverSwitchedException 이미 조회를 전환했을 때
     */
    Optional<CentralVerification> verify(VerificationChunk chunk);

    /** 조회를 전환하거나 검증을 무효로 한다. */
    HandoverSwitch switchHandover(long endAppliedNo, SwitchHandoverCommand command);

    /**
     * 상세 한 묶음을 넘긴 결과
     *
     * @param createdCount 중앙에 없어 새로 만든 건수
     * @param mergedCount 이미 있어 합친 건수
     * @param unlinkedCount 회원 연결 없이 저장한 건수
     */
    record PreservedCount(int createdCount, int mergedCount, int unlinkedCount) {}

    /** 이미 조회를 전환해 상세와 검증을 더 받지 않는다. */
    final class HandoverSwitchedException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public HandoverSwitchedException(Throwable cause) {
            super("이미 조회를 전환한 지자체입니다", cause);
        }
    }

    /** 이미 확정한 검증 차수다. 다음 차수로 보낸다. */
    final class RoundConfirmedException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public RoundConfirmedException(Throwable cause) {
            super("이미 확정한 검증 차수입니다", cause);
        }
    }
}
