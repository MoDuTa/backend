package com.moduta.prediction.infra.storage;

import com.moduta.prediction.application.port.ExportStoragePort;
import java.nio.file.Path;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/** 내보내기 버킷(S3). 우리 권한은 자기 지자체 경로에 올리기뿐이라 있는 파일인지 미리 확인하지 않는다(공통 설계 10.4). */
public class S3ExportStorageAdapter implements ExportStoragePort {

    private final S3Client s3;
    private final String bucket;

    public S3ExportStorageAdapter(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    @Override
    public void upload(String objectKey, Path file) {
        if (bucket.isBlank()) {
            throw new IllegalStateException("내보내기 버킷 이름(moduta.prediction.export.bucket)이 없습니다");
        }
        s3.putObject(
                request -> request.bucket(bucket).key(objectKey).contentType("text/csv; charset=utf-8"),
                RequestBody.fromFile(file));
    }
}
