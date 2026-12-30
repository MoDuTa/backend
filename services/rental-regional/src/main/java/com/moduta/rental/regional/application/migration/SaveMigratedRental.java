package com.moduta.rental.regional.application.migration;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.migration.dto.SaveMigratedRentalCommand;
import com.moduta.rental.regional.application.migration.dto.SaveMigratedRentalResult;
import com.moduta.rental.regional.application.port.MigratedRentalEventPort;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.migration.MigratedRental;
import com.moduta.rental.regional.domain.migration.MigratedRentalRepository;
import com.moduta.rental.regional.domain.migration.MigrationHeldField;
import com.moduta.rental.regional.domain.migration.MigrationOutcome;
import com.moduta.rental.regional.domain.migration.MigrationRequest;
import com.moduta.rental.regional.domain.migration.MigrationRequestRepository;
import com.moduta.rental.regional.domain.withdrawal.WithdrawalRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-RNT-35 이관된 과거 대여 저장(과거 대여 저장). 자전거 상태, 이용자 자리, 재고를 바꾸지 않는다.
 *
 * <p>내용이 같은 요청은 회원도 같아 회원별 잠금에서 차례로 처리된다. 그래서 행을 넣지 못했으면 내용이 다른 요청이 먼저 저장한 것이다.
 */
@Service
@RequiredArgsConstructor
public class SaveMigratedRental {

    private final MigrationRequestRepository requests;
    private final MigratedRentalRepository rentals;
    private final WithdrawalRepository withdrawals;
    private final BikeCopyRepository bikes;
    private final StationCopyRepository stations;
    private final MigratedRentalEventPort events;
    private final BusinessNumbers numbers;
    private final DeploymentNames names;
    private final DatabaseTime databaseTime;

    /**
     * 저장하거나 처음 결과를 돌려준다. 보류는 저장하지 않아 다시 오면 다시 판정한다.
     *
     * @throws BusinessException 같은 반영 요청 번호이거나 같은 원본인데 내용이 다를 때(E1)
     */
    @Transactional
    public SaveMigratedRentalResult execute(SaveMigratedRentalCommand command) {
        withdrawals.lockUser(command.getUserId());
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        String contentHash = command.contentHash();

        // 이미 확정한 결과가 탈퇴 판정보다 먼저다(D-RNT-147)
        Optional<MigrationRequest> first = requests.findAll(List.of(command.getReflectRequestId())).stream()
                .findFirst();
        if (first.isPresent()) {
            requireSame(contentHash, first.get().contentHash());
            return answer(command, first.get());
        }
        Optional<MigratedRental> origin = rentals.findByOrigin(command.getLegacyOrgId(), command.getLegacyRentalId());
        if (origin.isPresent()) {
            requireSame(contentHash, origin.get().getContentHash());
            return confirm(command, MigrationRequest.linked(command.getReflectRequestId(), origin.get()), now);
        }
        if (withdrawals.isConfirmed(command.getUserId())) {
            return confirm(command, MigrationRequest.withdrawn(command.getReflectRequestId(), contentHash), now);
        }
        List<MigrationHeldField> heldFields = findHeldFields(command);
        if (!heldFields.isEmpty()) {
            return new SaveMigratedRentalResult(
                    command.getReflectRequestId(), MigrationOutcome.HELD, null, heldFields, null);
        }

        MigratedRental rental = toRental(command, contentHash, now);
        requireInserted(rentals.insertIfAbsent(rental));
        SaveMigratedRentalResult result =
                confirm(command, MigrationRequest.saved(command.getReflectRequestId(), rental), now);
        events.publishSaved(rental, command.getUserId());
        return result;
    }

    private SaveMigratedRentalResult confirm(
            SaveMigratedRentalCommand command, MigrationRequest request, OffsetDateTime now) {
        requireInserted(requests.insertIfAbsent(request, now));
        return answer(command, request);
    }

    /** 저장한 값을 다시 읽어 답한다. 처음 답과 다시 온 요청의 답이 같아진다. */
    private SaveMigratedRentalResult answer(SaveMigratedRentalCommand command, MigrationRequest request) {
        @Nullable String historyId = request.historyId();
        @Nullable
        MigratedRental rental = historyId == null
                ? null
                : rentals.findAll(List.of(historyId)).getFirst().toBuilder()
                        // 탈퇴로 지운 뒤에도 부르는 쪽이 처음 결과와 대조할 수 있게 요청의 값으로 답한다
                        .userId(command.getUserId())
                        .build();
        return new SaveMigratedRentalResult(
                request.reflectRequestId(), request.outcome(), request.rejectReason(), null, rental);
    }

    private List<MigrationHeldField> findHeldFields(SaveMigratedRentalCommand command) {
        List<MigrationHeldField> heldFields = new ArrayList<>();
        if (!bikes.exists(command.getBikeNo())) {
            heldFields.add(MigrationHeldField.BIKE);
        }
        if (stations.findStatus(command.getRentStationId()).isEmpty()) {
            heldFields.add(MigrationHeldField.RENT_STATION);
        }
        if (stations.findStatus(command.getReturnStationId()).isEmpty()) {
            heldFields.add(MigrationHeldField.RETURN_STATION);
        }
        return heldFields;
    }

    private MigratedRental toRental(SaveMigratedRentalCommand command, String contentHash, OffsetDateTime now) {
        return MigratedRental.builder()
                .historyId(numbers.next(names.tenantId().orElseThrow()))
                .userId(command.getUserId())
                .legacyOrgId(command.getLegacyOrgId())
                .legacyRentalId(command.getLegacyRentalId())
                .bikeNo(command.getBikeNo())
                .rentStationId(command.getRentStationId())
                .returnStationId(command.getReturnStationId())
                .startedAt(command.getStartedAt())
                .endedAt(command.getEndedAt())
                .endReason(command.getEndReason())
                .legacyFee(command.getLegacyFee())
                .legacyFeeUnit(command.getLegacyFeeUnit())
                .contentHash(contentHash)
                .savedAt(now)
                .build();
    }

    private static void requireSame(String contentHash, String savedHash) {
        if (!contentHash.equals(savedHash)) {
            throw new BusinessException(RentalErrorCode.RNT_REQUEST_CONFLICT);
        }
    }

    private static void requireInserted(int inserted) {
        if (inserted == 0) {
            throw new BusinessException(RentalErrorCode.RNT_REQUEST_CONFLICT);
        }
    }
}
