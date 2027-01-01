package com.moduta.prediction.application.export;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lombok.extern.slf4j.Slf4j;

/** 올리기 전에 적어 두는 임시 CSV 파일. 하루 치가 100MB를 넘을 수 있어 메모리에 모으지 않는다. 닫으면 지운다. */
@Slf4j
final class CsvFile implements AutoCloseable {

    private final Path path;
    private final BufferedWriter writer;
    private int rowCount;

    private CsvFile(Path path, BufferedWriter writer) {
        this.path = path;
        this.writer = writer;
    }

    static CsvFile create(String header) {
        try {
            Path path = Files.createTempFile("prediction-export-", ".csv");
            CsvFile file = new CsvFile(path, Files.newBufferedWriter(path));
            file.write(header);
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void add(String line) {
        write(line);
        rowCount++;
    }

    /** 다 적은 파일. 이 뒤에는 더 적을 수 없다. */
    Path complete() {
        try {
            writer.close();
            return path;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 머리줄을 뺀 줄 수 */
    int rowCount() {
        return rowCount;
    }

    /** 지우지 못해도 만든 결과를 바꾸지 않는다. */
    @Override
    public void close() {
        try {
            writer.close();
        } catch (IOException e) {
            log.warn("내보내기의 임시 파일을 닫지 못했습니다: {}", path, e);
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("내보내기의 임시 파일을 지우지 못했습니다: {}", path, e);
        }
    }

    private void write(String line) {
        try {
            writer.write(line);
            writer.write('\n');
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
