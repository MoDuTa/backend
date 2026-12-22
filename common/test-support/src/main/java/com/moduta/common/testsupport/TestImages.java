package com.moduta.common.testsupport;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Properties;

/** 시험 컨테이너의 이미지. 판은 {@code gradle/libs.versions.toml}에 있다. */
final class TestImages {

    private TestImages() {}

    static String get(String name) {
        Properties images = new Properties();
        try (InputStream in = TestImages.class.getResourceAsStream("/moduta-test-images.properties")) {
            images.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return images.getProperty(name);
    }
}
