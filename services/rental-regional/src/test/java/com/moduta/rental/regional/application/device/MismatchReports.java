package com.moduta.rental.regional.application.device;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;

import com.moduta.rental.regional.application.device.dto.ReportSignatureMismatchCommand;
import com.moduta.rental.regional.domain.device.CandidateResult;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rent.RentTicket;
import com.moduta.rental.regional.domain.rent.RentTicketRepository;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** 서명 불일치 보고 시험의 시도권과 보고. 사전 조회의 나머지 조건은 보지 않도록 시도권을 바로 넣는다. */
record MismatchReports(RentTicketRepository tickets) {

    /** {@code issuedAt}에 받은 대여 시도권의 대여 요청 번호 */
    String ticket(String userId, String bikeNo, OffsetDateTime issuedAt) {
        String id = "001-" + UUID.randomUUID();
        tickets.replaceValid(new RentTicket(id, userId, bikeNo, STATION, "P1", "PASS-1", 60, issuedAt));
        return id;
    }

    /** 응답마다 후보 하나인 보고. 응답이 없던 후보는 null이다. */
    static ReportSignatureMismatchCommand report(
            String userId, String bikeNo, String rentRequestId, @Nullable SignedText... responses) {
        List<CandidateResult> candidates = Arrays.stream(responses)
                .map(response -> new CandidateResult(-58, response))
                .toList();
        return ReportSignatureMismatchCommand.builder()
                .userId(userId)
                .bikeNo(bikeNo)
                .rentRequestId(rentRequestId)
                .candidates(candidates)
                .build();
    }

    /** {@code signer}가 서명한 응답. 자전거의 단말이 아니면 서명이 틀린 응답이다. */
    static SignedText signedBy(TestDevice signer) {
        return signer.signText(Map.of("purpose", "RENT", "bikeNo", signer.bikeNo()));
    }
}
