-- ShedLock 분산 락. 여러 인스턴스가 같은 스케줄 작업(가격 수집 배치 등)을 동시에 돌리지 않게 한다.
CREATE TABLE shedlock
(
    name       VARCHAR(64)  NOT NULL PRIMARY KEY,
    lock_until TIMESTAMP(3) NOT NULL,
    locked_at  TIMESTAMP(3) NOT NULL,
    locked_by  VARCHAR(255) NOT NULL
);
