package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.BikeType;
import com.moduta.bike.domain.BikeWriteRepository;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIK-02 자전거 조회와 기본 정보 수정. 종류 변경은 사본 버전을 유지한다. */
@Service
@RequiredArgsConstructor
public class ChangeBikeType {
    public record Command(
            @Nullable String expectedBikeType,
            @Nullable String bikeType,
            @Nullable String changeReason) {}

    public record Result(String bikeNo, BikeType bikeType, boolean changed) {}

    private final BikeWriteRepository bikes;
    private final DeploymentNames names;
    private final BusinessNumbers numbers;
    private final Clock clock;

    @Transactional
    public Result execute(String ref, String actor, Command command) {
        BikeNumber.requireRef(ref, names.tenantId().orElseThrow().value());
        var target = BikeType.fromInput(command.bikeType());
        String expected = command.expectedBikeType();
        String reason = command.changeReason();
        if (expected == null
                || !(expected.equals("STANDARD") || expected.equals("ELECTRIC"))
                || reason == null
                || reason.isBlank()
                || reason.indexOf(0) >= 0) {
            throw new BusinessException(BIK_INVALID_REQUEST);
        }
        var bike = bikes.lock(ref).orElseThrow(() -> new BusinessException(BIK_NOT_FOUND));
        if (bike.bikeType() == target) return new Result(bike.bikeNo(), target, false);
        if (!bike.bikeType().name().equals(expected)) throw new BusinessException(BIK_TYPE_CONFLICT);
        bikes.change(bike, target, numbers.next(), actor, reason.strip(), clock.instant());
        return new Result(bike.bikeNo(), target, true);
    }
}
