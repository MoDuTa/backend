package com.moduta.prediction.config;

import java.time.LocalTime;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.format.annotation.DateTimeFormat;

/**
 * AI팀 자료 내보내기(F-PRD-08). 시작 시각은 {@code moduta.prediction.export-cron}에 둔다. 시작 시각, 마감, AI 서버가 그날 파일을 쓰기 시작하는 시각은 함께
 * 옮긴다.
 *
 * @param deadline 대여소 기준정보 파일의 올리기 마감. 한국 시각({@code HH:mm})
 * @param bucket 내보내기 버킷의 이름. 인프라팀이 정한다. 비어 있으면 내보내기가 실패로 남는다
 * @param region 버킷의 AWS 리전
 */
@ConfigurationProperties("moduta.prediction.export")
public record ExportProperties(
        @DefaultValue("03:50") @DateTimeFormat(pattern = "HH:mm")
        LocalTime deadline,

        @DefaultValue("") String bucket,
        @DefaultValue("ap-northeast-2") String region) {}
