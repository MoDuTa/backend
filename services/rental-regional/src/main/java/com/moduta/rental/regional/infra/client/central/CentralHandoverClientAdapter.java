package com.moduta.rental.regional.infra.client.central;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.rental.regional.application.handover.dto.CentralVerification;
import com.moduta.rental.regional.application.handover.dto.HandoverSwitch;
import com.moduta.rental.regional.application.handover.dto.SwitchHandoverCommand;
import com.moduta.rental.regional.application.handover.dto.VerificationChunk;
import com.moduta.rental.regional.application.port.HandoverPort;
import com.moduta.rental.regional.config.HandoverProperties;
import com.moduta.rental.regional.domain.rental.HandoverRide;
import com.moduta.rental.regional.domain.rental.RentalFee;
import com.moduta.rental.regional.domain.report.UserReport;
import com.moduta.rental.regional.infra.client.central.dto.PreserveRidesClientRequest;
import com.moduta.rental.regional.infra.client.central.dto.PreserveRidesClientResponse;
import com.moduta.rental.regional.infra.client.central.dto.SwitchHandoverClientRequest;
import com.moduta.rental.regional.infra.client.central.dto.SwitchHandoverClientResponse;
import com.moduta.rental.regional.infra.client.central.dto.VerificationClientRequest;
import com.moduta.rental.regional.infra.client.central.dto.VerificationClientResponse;
import com.moduta.rental.regional.infra.client.central.dto.VerificationClientResponse.QueryResults;
import com.moduta.rental.regional.infra.client.central.dto.VerificationClientResponse.RoleResult;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 중앙 rental의 철거 전 보존, 인수 검증, 조회 전환(API-RNT-52~54). */
@Slf4j
@Component
@RequiredArgsConstructor
class CentralHandoverClientAdapter implements HandoverPort {

    private static final String SWITCHED = "RNT_HANDOVER_SWITCHED";
    private static final String CONFLICT = "RNT_REQUEST_CONFLICT";
    /** 응답이 없거나 5xx일 때 같은 요청을 다시 보내는 횟수(안)(D-RNT-209) */
    private static final int MAX_RESENDS = 2;

    private static final int SERVER_ERROR = 500;

    private final CentralHandoverClient client;
    private final CentralVerificationClient verifications;
    private final HandoverProperties properties;
    private final DeploymentNames names;

    @Override
    public PreservedCount preserve(long endAppliedNo, List<HandoverRide> rides, Map<String, String> stationNames) {
        PreserveRidesClientRequest request = PreserveRidesClientRequest.builder()
                .endAppliedNo(endAppliedNo)
                .rides(rides.stream().map(ride -> toRide(ride, stationNames)).toList())
                .build();
        try {
            PreserveRidesClientResponse data =
                    send(() -> client.preserveRides(tenantId(), request).data());
            return new PreservedCount(
                    require(data.getCreatedCount(), "createdCount"),
                    require(data.getMergedCount(), "mergedCount"),
                    require(data.getUnlinkedIds(), "unlinkedIds").size());
        } catch (RemoteCallException e) {
            throw e.hasCode(SWITCHED) ? new HandoverSwitchedException(e) : e;
        }
    }

    @Override
    public Optional<CentralVerification> verify(VerificationChunk chunk) {
        VerificationClientRequest request = VerificationClientRequest.builder()
                .endAppliedNo(chunk.getEndAppliedNo())
                .verifyRound(chunk.getVerifyRound())
                .baseAt(chunk.getBaseAt())
                .sourceCount(chunk.getSourceCount())
                .sourceDigest(chunk.getRides().stream()
                        .map(ride -> new VerificationClientRequest.Source(ride.rideId(), ride.feeRevision()))
                        .toList())
                .lastChunk(chunk.isLastChunk())
                .verifiedBy(chunk.getOperatorId())
                .build();
        try {
            return toVerification(
                    send(() -> verifications.verify(tenantId(), request).data()));
        } catch (RemoteCallException e) {
            if (e.hasCode(CONFLICT)) {
                throw new RoundConfirmedException(e);
            }
            throw e.hasCode(SWITCHED) ? new HandoverSwitchedException(e) : e;
        }
    }

    @Override
    public HandoverSwitch switchHandover(long endAppliedNo, SwitchHandoverCommand command) {
        SwitchHandoverClientRequest request = SwitchHandoverClientRequest.builder()
                .endAppliedNo(endAppliedNo)
                .verifyRound(command.verifyRound())
                .action(command.action().name())
                .operatorId(command.operatorId())
                .build();
        SwitchHandoverClientResponse data =
                send(() -> client.switchHandover(tenantId(), request).data());
        return new HandoverSwitch(
                require(data.getSwitched(), "isSwitched"), data.getSwitchedAt(), data.getInvalidatedAt());
    }

    /** 앞 요청이 아직 처리되고 있을 수 있어 간격을 두고 다시 보낸다. 업무 거절은 다시 보내지 않는다. */
    private <T> T send(Supplier<T> call) {
        for (int resent = 0; ; resent++) {
            try {
                return call.get();
            } catch (RemoteCallException e) {
                Integer status = e.getStatus();
                boolean isRejected = status != null && status < SERVER_ERROR;
                if (isRejected || resent >= MAX_RESENDS) {
                    throw e;
                }
                log.warn(
                        "{}. {}초 뒤 같은 요청을 다시 보냅니다",
                        e.getMessage(),
                        properties.resendInterval().toSeconds());
                waitBeforeResend();
            }
        }
    }

    private void waitBeforeResend() {
        try {
            Thread.sleep(properties.resendInterval());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("다시 보내기를 기다리다가 중단됐습니다", e);
        }
    }

    private static PreserveRidesClientRequest.Ride toRide(HandoverRide ride, Map<String, String> stationNames) {
        String returnStationId = ride.getReturnStationId();
        return PreserveRidesClientRequest.Ride.builder()
                .rideId(ride.getRideId())
                .userId(ride.getUserId())
                .bikeNo(ride.getBikeNo())
                .startedAt(ride.getStartedAt())
                .dueAt(ride.getDueAt())
                .endedAt(ride.getEndedAt())
                .rentStationId(ride.getRentStationId())
                .returnStationId(returnStationId)
                .rentStationName(stationNames.get(ride.getRentStationId()))
                .returnStationName(returnStationId == null ? null : stationNames.get(returnStationId))
                .endReason(ride.getEndReason().name())
                .lateReturn(ride.getLateReturn())
                .feeRevision(ride.getFeeRevision())
                .feeAmount(ride.getFeeAmount())
                .legacyFeeUnit(ride.getLegacyFeeUnit())
                .fees(ride.getFees().stream()
                        .map(CentralHandoverClientAdapter::toFee)
                        .toList())
                .reports(ride.getReports().stream()
                        .map(CentralHandoverClientAdapter::toReport)
                        .toList())
                .retainUntil(ride.retainUntil())
                .build();
    }

    private static PreserveRidesClientRequest.Fee toFee(RentalFee fee) {
        return PreserveRidesClientRequest.Fee.builder()
                .revision(fee.revision())
                .amount(fee.amount())
                .endReason(fee.endReason().name())
                .endedAt(fee.endedAt())
                .correctionCause(fee.correctionCause())
                .confirmedAt(fee.confirmedAt())
                .billingResult(fee.billingResult())
                .build();
    }

    private static PreserveRidesClientRequest.Report toReport(UserReport report) {
        return PreserveRidesClientRequest.Report.builder()
                .reportId(report.reportId())
                .reportType(report.reportType().name())
                .reportedAt(report.reportedAt())
                .status(report.status())
                .resolution(report.resolution())
                .resolvedAt(report.resolvedAt())
                .build();
    }

    /** 마지막 묶음 전에는 통과 여부가 없다. */
    private static Optional<CentralVerification> toVerification(VerificationClientResponse data) {
        Boolean isPassed = data.getPassed();
        if (isPassed == null) {
            return Optional.empty();
        }
        return Optional.of(CentralVerification.builder()
                .verifyRound(require(data.getVerifyRound(), "verifyRound"))
                .passed(isPassed)
                .sourceCount(require(data.getSourceCount(), "sourceCount"))
                .receivedCount(require(data.getReceivedCount(), "receivedCount"))
                .missingCount(require(data.getMissingCount(), "missingCount"))
                .mismatchCount(require(data.getMismatchCount(), "mismatchCount"))
                .missingIds(data.getMissingIds())
                .mismatchIds(data.getMismatchIds())
                .failedRoles(failedRoles(require(data.getQueryResults(), "queryResults")))
                .build());
    }

    private static List<String> failedRoles(QueryResults results) {
        return Stream.of(
                        failedRole("시민 본인", results.getCitizen()),
                        failedRole("지자체 관리자", results.getTenantAdmin()),
                        failedRole("중앙 관리자", results.getCentralAdmin()))
                .flatMap(Optional::stream)
                .toList();
    }

    private static Optional<String> failedRole(String role, @Nullable RoleResult result) {
        return result != null && Boolean.TRUE.equals(result.getSuccess()) ? Optional.empty() : Optional.of(role);
    }

    private static <T> T require(@Nullable T value, String field) {
        if (value == null) {
            throw new IllegalArgumentException("중앙 rental의 답이 계약과 다릅니다. 없는 값: " + field);
        }
        return value;
    }

    private String tenantId() {
        return names.tenantId().orElseThrow().value();
    }
}
