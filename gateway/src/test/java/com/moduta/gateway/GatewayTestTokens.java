package com.moduta.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.*;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.*;
import java.security.*;
import java.time.Instant;
import java.util.*;

/** F-GWY-01 통합 시험에서 account 공개키 응답과 일치하는 토큰을 발급한다. */
final class GatewayTestTokens {
    private final KeyPair pair;

    GatewayTestTokens() throws NoSuchAlgorithmException {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        pair = generator.generateKeyPair();
    }

    MappingBuilder signingKeys() {
        return get(urlEqualTo("/internal/account/signing-keys")).willReturn(okJson("""
            {"data":{"keys":[{"keyId":"fixture","algorithm":"RS256","use":"CURRENT","validFrom":"2020-01-01T00:00:00Z","publicKey":"%s"}],"issuedAt":"%s"}}
            """.formatted(
                        Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()), Instant.now())));
    }

    String issue(String user, String session, long version, int seconds) throws JOSEException {
        Instant now = Instant.now();
        var jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("fixture").build(),
                new JWTClaimsSet.Builder()
                        .issuer("account")
                        .audience("gateway")
                        .subject(user)
                        .claim("sessionId", session)
                        .claim("sessionVersion", version)
                        .issueTime(Date.from(now.minusSeconds(30)))
                        .expirationTime(Date.from(now.plusSeconds(seconds)))
                        .build());
        jwt.sign(new RSASSASigner(pair.getPrivate()));
        return "Bearer " + jwt.serialize();
    }
}
