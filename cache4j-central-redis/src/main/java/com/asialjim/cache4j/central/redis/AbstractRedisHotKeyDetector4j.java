/*
 * Copyright 2014-2026 <a href="mailto:asialjim@qq.com">Asial Jim</a>
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.asialjim.cache4j.central.redis;

import com.asialjim.cache4j.central.AbstractCentralHotKeyDetector4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Redis 语义下的热 key 探测：按窗口分表的热度 HASH。
 *
 * <h2>窗口由实现用服务端时间算</h2>
 * <p>{@link RedisClient4j#accumulateHotKey} / {@link RedisClient4j#readHotKeyCounts}
 * 只接收<strong>前缀 + 窗口长度</strong>，窗口段的实际取值由实现用
 * {@code redis.call('TIME')} 算出后拼接。</p>
 *
 * <p>这样做的理由很硬：窗口只能用中央时钟划分。装完系统没同步 NTP、容器长期漂移、
 * 云主机迁移跳变——这些都会让节点算出不同的窗口，各自的 {@code HINCRBY} 落进不同的
 * HASH，合并读取时互相看不到。（时区不是问题：{@code currentTimeMillis} 是 UTC epoch，
 * 跨时区取值相同。）</p>
 *
 * <p>反过来说，<strong>不能让调用方先 {@code TIME} 再拼 key</strong>——那是两次往返，
 * 而窗口本来就该由服务端时间决定，放实现里是唯一既省往返又正确的位置。</p>
 *
 * @author Asial Jim
 */
public abstract class AbstractRedisHotKeyDetector4j extends AbstractCentralHotKeyDetector4j {

    /**
     * 本类的日志器。
     */
    private static final Logger LOGGER = LoggerFactory.getLogger(AbstractRedisHotKeyDetector4j.class);

    private static final RedisKeyLayout4j LAYOUT = RedisKeyLayout4j.INSTANCE;

    /**
     * @return Redis 客户端
     */
    /**
     * 提供 Redis 客户端。
     *
     * <p>骨架不关心客户端从哪来（Spring 注入、手工构造都可能），
     * 只要求子类把它交出来。热度相关的读写在父类里统一实现。</p>
     *
     * @return Redis 客户端
     */
    protected abstract RedisClient4j<?> client();

    @Override
    protected void accumulate(Map<String, Long> batch, CacheStrategy strategy) {
        LOGGER.debug("[{}]-{}-{}", "Redis热度探测器", "上报热度",
                "ns=" + strategy.namespace() + " key数=" + (batch == null ? 0 : batch.size()));
        if (batch == null || batch.isEmpty()) {
            return;
        }
        client().accumulateHotKey(
                LAYOUT.hotKeyPrefix(strategy.namespace()), windowSeconds(strategy), batch);
    }

    @Override
    protected Map<String, Long> readCounts(Set<String> keys, CacheStrategy strategy) {
        LOGGER.debug("[{}]-{}-{}", "Redis热度探测器", "批量读热度",
                "ns=" + strategy.namespace() + " key数=" + (keys == null ? 0 : keys.size()));
        if (keys == null || keys.isEmpty()) {
            return Map.of();
        }
        Map<String, Long> counts = client().readHotKeyCounts(
                LAYOUT.hotKeyPrefix(strategy.namespace()), windowSeconds(strategy), keys);
        return counts == null ? Map.of() : counts;
    }

    private static long windowSeconds(CacheStrategy strategy) {
        return Math.max(1L, Optional.ofNullable(strategy.hotWindow()).map(Supplier::get).orElse(30L));
    }
}
