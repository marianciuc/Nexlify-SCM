-- platform-commons: ShedLock table (JdbcTemplateLockProvider, usingDbTime) for @SchedulerLock jobs (ADR-019).
CREATE TABLE IF NOT EXISTS shedlock (
    name       VARCHAR(64)  NOT NULL PRIMARY KEY,
    lock_until TIMESTAMP    NOT NULL,
    locked_at  TIMESTAMP    NOT NULL,
    locked_by  VARCHAR(255) NOT NULL
);
