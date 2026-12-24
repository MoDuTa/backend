package com.moduta.account.config;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("moduta.account.signing")
public record SigningProperties(
        @DefaultValue("") String privateKey, @Nullable List<PublicKeySpec> keys) {
    public enum Use {
        CURRENT,
        NEXT,
        PREVIOUS
    }

    public record PublicKeySpec(
            String keyId,
            String publicKey,
            Use use,
            Instant validFrom,
            @Nullable Instant validUntil) {}

    @Override
    public String toString() {
        return "SigningProperties[redacted]";
    }
}
