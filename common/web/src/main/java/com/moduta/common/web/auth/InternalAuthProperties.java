package com.moduta.common.web.auth;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 받은 내부 토큰을 확인하는 설정(디렉터리 설계 7.5). 둘 중 하나만 넣는다.
 *
 * @param tokenHashesDir 배포에서 쓴다. 파일 이름이 서비스 주소({@code rental.region-001}), 내용이 토큰의 SHA-256인 폴더. Kubernetes
 *     Secret을 마운트하면 이 모양이 된다. 토큰을 바꾸는 동안에는 한 파일에 해시 두 개를 줄이나 쉼표로 나눠 적는다
 * @param tokenHashes 로컬과 시험에서 쓴다. 서비스 주소별 해시
 * @param refreshInterval 폴더를 다시 읽는 간격(안)
 */
@ConfigurationProperties("moduta.internal")
public record InternalAuthProperties(
        @Nullable Path tokenHashesDir,
        @Nullable Map<String, String> tokenHashes,
        @DefaultValue("1m") Duration refreshInterval) {}
