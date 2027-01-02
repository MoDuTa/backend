package com.moduta.rental.regional.application.request;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.field.dto.ApplyCenterIntakeResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.request.ExternalRequest;
import com.moduta.rental.regional.domain.request.ExternalRequestType;
import com.moduta.rental.regional.domain.request.RejectCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class FirstResultsTest {

    private static final ApplyCenterIntakeResult REJECTED =
            new ApplyCenterIntakeResult("I1", RejectCode.BIKE_NOT_REGISTERED, null);

    @Autowired
    FirstResults firstResults;

    @Test
    @DisplayName("D-RNT-195 저장할 때 같은 요청이 먼저 저장했으면 결과가 같을 때만 받는다. 그사이 사본이 와서 결과가 달라졌으면 되돌리고 나중에 다시 묻게 한다")
    void keepsFirst() {
        firstResults.save(intake("C1"), "BIKE_NOT_REGISTERED", REJECTED, START);

        firstResults.save(intake("C1"), "BIKE_NOT_REGISTERED", REJECTED, START);
        assertThatThrownBy(() -> firstResults.save(
                        intake("C1"), "APPLIED", new ApplyCenterIntakeResult("I1", null, UsageStatus.IN_REPAIR), START))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE));
        assertThatThrownBy(() -> firstResults.save(intake("C2"), "BIKE_NOT_REGISTERED", REJECTED, START))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));
        assertThat(firstResults.find(intake("C1"), ApplyCenterIntakeResult.class))
                .contains(REJECTED);
    }

    private static ExternalRequest intake(String centerId) {
        return ExternalRequest.of(ExternalRequestType.INBOUND, "I1", "001-000009", START, centerId, START);
    }
}
