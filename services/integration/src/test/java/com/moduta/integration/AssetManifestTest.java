package com.moduta.integration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.integration.application.ReceiveAssets;
import com.moduta.integration.application.ReceiveAssets.*;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AssetManifestTest {
    @Test
    @DisplayName("F-ITG-01 지역 격리와 묶음 누락, 상위 경로와 용량 검사")
    void files() {
        var a = new FileEntry("STATION", "a.csv", 10000000, 1, "a".repeat(64));
        var b = new FileEntry("BIKE", "b.csv", 100, 1, "b".repeat(64));
        ReceiveAssets.validate(manifest(List.of(a, b)), "001");
        assertThatThrownBy(() -> ReceiveAssets.validate(manifest(List.of(a, b)), "002"))
                .isInstanceOf(IllegalArgumentException.class);
        for (var wrong : List.of(
                List.of(a),
                List.of(a, a),
                List.of(a, new FileEntry("BIKE", "../b.csv", 1, 1, "a".repeat(64))),
                List.of(a, new FileEntry("BIKE", "b.csv", 10000001, 1, "b".repeat(64)))))
            assertThatThrownBy(() -> ReceiveAssets.validate(manifest(wrong), "001"))
                    .isInstanceOf(IllegalArgumentException.class);
    }

    private Manifest manifest(List<FileEntry> files) {
        return new Manifest(
                "001",
                "config",
                "ORG",
                "SYS",
                "V1",
                "V1",
                "DATASET",
                "V1",
                "B1",
                OffsetDateTime.parse("2099-01-01T00:00Z"),
                files);
    }
}
