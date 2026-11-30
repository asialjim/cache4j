-- 三种本地策略各一张表，字段完全一样，方便对比行为差异
CREATE TABLE IF NOT EXISTS static_entry
(
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    name       VARCHAR(128) NOT NULL,
    payload    VARCHAR(512),
    created_at DATETIME
);

CREATE TABLE IF NOT EXISTS dynamic_entry
(
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    name       VARCHAR(128) NOT NULL,
    payload    VARCHAR(512),
    created_at DATETIME
);

CREATE TABLE IF NOT EXISTS none_entry
(
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    name       VARCHAR(128) NOT NULL,
    payload    VARCHAR(512),
    created_at DATETIME
);
