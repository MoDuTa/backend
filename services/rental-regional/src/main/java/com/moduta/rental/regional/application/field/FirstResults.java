package com.moduta.rental.regional.application.field;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.request.ExternalRequest;
import com.moduta.rental.regional.domain.request.ExternalRequestRepository;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 같은 번호로 다시 온 요청에 처음 결과를 돌려준다(D-RNT-192). 자전거를 잠근 뒤에 부른다. */
@Component
@RequiredArgsConstructor
class FirstResults {

    private final ExternalRequestRepository requests;
    private final JsonMapper json;

    /** @throws BusinessException 같은 번호인데 내용이 다를 때 */
    <T> Optional<T> find(ExternalRequest request, Class<T> resultType) {
        return requests.find(request.type(), request.requestId()).map(stored -> {
            if (!request.contentHash().equals(stored.contentHash())) {
                throw new BusinessException(RentalErrorCode.RNT_REQUEST_CONFLICT);
            }
            return json.readValue(stored.result(), resultType);
        });
    }

    /**
     * 확정한 결과를 업무 변경과 함께 남긴다.
     *
     * @throws BusinessException 다른 자전거로 온 같은 번호의 요청이 먼저 저장했을 때. 이 요청의 변경을 모두 되돌리고, 다시 오면 저장된 결과와 대조한다
     */
    void save(ExternalRequest request, String resultCode, Object result, OffsetDateTime now) {
        if (requests.insertIfAbsent(request, resultCode, json.writeValueAsString(result), now) == 0) {
            throw new BusinessException(RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE);
        }
    }
}
