package com.moduta.station.api.internal;

import static com.moduta.station.domain.StationErrorCode.STN_AREA_UNAVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.station.api.internal.mapper.InternalAdminAreaApiMapper;
import com.moduta.station.application.area.ListAdminAreas;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

/** F-STN-11 사본 대조용 조회. 관할표 일부만 보고 저장하는 것을 막는다. */
class InternalAdminAreaControllerTest {
    static RuntimeException[] storageErrors() {
        return new RuntimeException[] {
            new CannotCreateTransactionException("DB 연결 오류"), new DataAccessResourceFailureException("조회 중 오류")
        };
    }

    @ParameterizedTest
    @MethodSource("storageErrors")
    @DisplayName("F-STN-11 E1 관할표 연결·조회 실패는 부분 결과를 보내지 않고 재시도를 알린다")
    void rejectsUnavailableDirectory(RuntimeException failure) {
        ListAdminAreas list = mock();
        InternalAdminAreaApiMapper mapper = mock();
        var controller = new InternalAdminAreaController(list, mapper);
        when(list.execute("cursor")).thenThrow(failure);
        assertThatThrownBy(() -> controller.listAdminAreas("cursor"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(STN_AREA_UNAVAILABLE));
        verifyNoInteractions(mapper);
    }
}
