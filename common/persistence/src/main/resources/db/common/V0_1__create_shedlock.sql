-- 주기 작업의 실행 잠금(공통 API·DB 규격 10장). ShedLock 라이브러리가 정한 모양이라 ERD에는 없다.
CREATE TABLE shedlock (
    name       varchar(64)  NOT NULL,
    lock_until timestamptz  NOT NULL,
    locked_at  timestamptz  NOT NULL,
    locked_by  varchar(255) NOT NULL,
    CONSTRAINT pk_shedlock PRIMARY KEY (name)
);
