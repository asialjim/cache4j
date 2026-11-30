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

-- 缓存策略表：列与 CacheStrategyProperty 的 36 个字段一一对应（驼峰转下划线），
-- 另加 enabled / updated_at 两个运维字段。改这里即可调整行为，不用发版。
CREATE TABLE IF NOT EXISTS cache_strategy
(
    -- --- 缓存生命 ---
    namespace              VARCHAR(128) NOT NULL PRIMARY KEY COMMENT '命名空间',
    description            VARCHAR(256) COMMENT '用途说明',
    version                INT COMMENT '策略版本号',
    local_strategy         VARCHAR(16) COMMENT 'NONE / STATIC / DYNAMIC',

    -- --- 本地容量与 TTL ---
    local_max_size         BIGINT COMMENT '本地最大条目数；单位=个',
    local_ttl              BIGINT COMMENT '本地条目存活时长；单位=秒',
    local_null_ttl_divisor INT COMMENT '本地负副本 TTL 倍率',

    -- --- 本地：版本对账 ---
    version_check_interval BIGINT COMMENT '对账间隔；单位=秒',
    version_jitter         BIGINT COMMENT '对账抖动；单位=秒',
    version_retry_backoff  BIGINT COMMENT '对账失败重试退避；单位=秒',
    reconcile_batch_size   INT COMMENT '对账每批 key 数',
    reconcile_partitions   INT COMMENT '对账分区数',

    -- --- 本地：热 key 判定（仅 DYNAMIC）---
    hot_threshold_qps      BIGINT COMMENT '升热阈值（QPS）',
    cool_qps               BIGINT COMMENT '降温阈值（QPS）',
    hot_window             BIGINT COMMENT '热度统计窗口；单位=秒',
    hot_window_slices      INT COMMENT '热度窗口切片数',
    max_hot_keys           INT COMMENT '热 key 上限',
    hot_sync_interval      BIGINT COMMENT '热 key 同步间隔；单位=秒',
    hot_cooldown           BIGINT COMMENT '升热后冷却时长；单位=秒',
    coordination           VARCHAR(32) COMMENT '协调模式',
    sketch_width_bits      INT COMMENT '热度草图宽度（比特）',
    sketch_depth           INT COMMENT '热度草图层数',
    hot_report_partitions  INT COMMENT '热度上报分区数',
    hot_report_batch_max   INT COMMENT '热度上报单批上限',
    candidate_capacity     INT COMMENT '热 key 候选队列容量',

    -- --- 本地：中央侧阈值（仅 GLOBAL 协调）---
    global_window          BIGINT COMMENT '全局热度窗口；单位=秒',
    global_hot_qps         BIGINT COMMENT '全局升热阈值（QPS）',
    global_cool_qps        BIGINT COMMENT '全局降温阈值（QPS）',
    global_demote_windows  INT COMMENT '全局降温需连续命中的窗口数',
    global_stale_windows   INT COMMENT '全局过期需连续未更新的窗口数',
    global_client_estimate INT COMMENT '客户端数量估算',

    -- --- 中央 ---
    central_ttl            BIGINT COMMENT '中央值存活时长；单位=秒',
    central_null_ttl       BIGINT COMMENT '中央负副本存活时长；单位=秒',
    central_ttl_jitter     DOUBLE COMMENT '中央 TTL 抖动比例（0~0.5）',
    fail_open              TINYINT(1) COMMENT '中央不可用时是否降级放行',
    allow_no_expiry        TINYINT(1) COMMENT '是否允许无过期',

    -- --- 运维 ---
    enabled                TINYINT(1) NOT NULL DEFAULT 1 COMMENT '关掉后回落到默认策略',
    updated_at             DATETIME COMMENT '最后修改时间'
);