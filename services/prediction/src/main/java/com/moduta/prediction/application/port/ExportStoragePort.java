package com.moduta.prediction.application.port;

import java.nio.file.Path;

/** AI팀이 파일을 읽어 가는 객체 보관처(공통 설계 10.4). 트랜잭션 밖에서 부른다. */
public interface ExportStoragePort {

    /** 같은 이름이 있으면 덮어쓴다. 올리지 못하면 예외를 던진다. */
    void upload(String objectKey, Path file);
}
