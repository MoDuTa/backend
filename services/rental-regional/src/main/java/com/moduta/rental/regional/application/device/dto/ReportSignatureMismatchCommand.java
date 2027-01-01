package com.moduta.rental.regional.application.device.dto;

import com.moduta.rental.regional.domain.device.CandidateResult;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 모든 후보의 서명이 틀렸다는 앱의 보고 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReportSignatureMismatchCommand {

    private final String userId;
    private final String bikeNo;
    private final String rentRequestId;
    private final List<CandidateResult> candidates;
}
