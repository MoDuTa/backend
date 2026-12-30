package com.moduta.rental.regional.application.rent;

import com.moduta.rental.regional.application.rent.dto.ReadRentRequestResult;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-02 대여 결과 확인. 시민 본인의 대여 요청만 준다. */
@Service
@RequiredArgsConstructor
public class ReadRentRequest {

    private final RentRequestReader reader;

    /** 본인의 대여 요청이 없으면 비어 있다(E1). */
    @Transactional(readOnly = true)
    public Optional<ReadRentRequestResult> execute(String userId, String rentRequestId) {
        return reader.find(userId, rentRequestId);
    }
}
