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

import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.central.AbstractCentralCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Redis 语义下的中央缓存骨架：把 {@link AbstractCentralCache4j} 的原语落到
 * {@link RedisClient4j} 上。
 *
 * <p>子类只需提供 {@link #client}。序列化、Lua、连接管理全在实现里，
 * 本类只负责一件事：<strong>算出 key 与 TTL，然后调用对应的语义方法</strong>。</p>
 *
 * <h2>关于 {@link Lookup} 里的版本</h2>
 * <p>{@code readRaw} 返回的 {@code Hit}/{@code Negative} 版本填 {@code 0}——
 * 不为了一个当前无人使用的字段多读一次版本。真实版本由
 * {@link AbstractRedisKeyVersionDetector4j#readVersions} 批量提供，
 * 那条路径才是版本的唯一用途。</p>
 *
 * @param <V> 值类型
 * @author Asial Jim
 */
@RequiredArgsConstructor
public abstract class AbstractRedisCentralCache4j<V> extends AbstractCentralCache4j<V> {

    /**
     * 本类的日志器。
     *
     * <p>不复用父类的 {@code log}：那是 {@code private}，父类用它记 failOpen 之类的
     * 中央层通用事件；这里记的是 Redis 这一侧的具体往返，两者混在一起反而不好筛。</p>
     */
    private static final Logger LOGGER = LoggerFactory.getLogger(AbstractRedisCentralCache4j.class);
    private static final RedisKeyLayout4j LAYOUT = RedisKeyLayout4j.INSTANCE;

    /**
     *  Redis 客户端
     */
    protected final RedisClient4j<V> client;

    @Override
    protected Lookup<V> readRaw(Cache4jKey key, CacheStrategy strategy) {
        // 三个 key 都从布局里算，保证与写入侧完全一致；
        // 实现方据此在一次往返里同时取回值与版本
        Lookup<V> lookup = client.read(
                LAYOUT.dataKey(key),
                LAYOUT.revisionKey(key.namespace()),
                LAYOUT.revisionField(key));
        LOGGER.debug("[{}]-{}-{}", "Redis中央缓存", "读RAW",
                (lookup == null || lookup.isMiss() ? "未命中" : "命中")
                        + " ns=" + key.namespace() + " key=" + key.localKey());
        return lookup == null ? Lookup.miss() : lookup;
    }

    @Override
    protected long writeRaw(Cache4jKey key, V value, long ttlSeconds, CacheStrategy strategy) {
        String dataKey = LAYOUT.dataKey(key);
        String revisionKey = LAYOUT.revisionKey(key.namespace());
        String revisionField = LAYOUT.revisionField(key);
        // Lua 脚本在一次往返里同时写数据与版本，并返回本次的版本号。
        // 把它原样往上交：调用方要用它来写本地副本，保证"值与版本同源"。
        long revision = value == null
                ? client.writeNegative(dataKey, ttlSeconds, revisionKey, revisionField)
                : client.write(dataKey, value, ttlSeconds, revisionKey, revisionField);
        LOGGER.debug("[{}]-{}-{}", "Redis中央缓存", "写RAW",
                (value == null ? "负副本" : "正副本")
                        + " ns=" + key.namespace() + " key=" + key.localKey()
                        + " ttl=" + ttlSeconds + "s rev=" + revision);
        return revision;
    }

    @Override
    protected Lookup<V> writeIfAbsentRaw(Cache4jKey key, V value, long ttlSeconds, CacheStrategy strategy) {
        String dataKey = LAYOUT.dataKey(key);
        String revisionKey = LAYOUT.revisionKey(key.namespace());
        String revisionField = LAYOUT.revisionField(key);
        if (value == null) {
            // 条件写的场景是"占位"：负副本本身就是"确认不存在"，拿它占位没有意义
            return Lookup.miss();
        }
        Lookup<V> result = client.writeIfAbsent(dataKey, value, ttlSeconds, revisionKey, revisionField);
        LOGGER.debug("[{}]-{}-{}", "Redis中央缓存", "条件写",
                "ns=" + key.namespace() + " key=" + key.localKey()
                        + (result.isMiss() ? " 写入成功" : " 已存在"));
        return result;
    }

    @Override
    protected void deleteRaw(Cache4jKey key, CacheStrategy strategy) {
        client.delete(
                LAYOUT.dataKey(key),
                LAYOUT.revisionKey(key.namespace()),
                LAYOUT.revisionField(key));
        LOGGER.debug("[{}]-{}-{}", "Redis中央缓存", "删RAW",
                "ns=" + key.namespace() + " key=" + key.localKey());
    }

    @Override
    protected void deleteNamespace(String namespace, CacheStrategy strategy) {
        // 前缀以冒号结尾，SCAN MATCH prefix* 会命中三类 key，一把全删
        client.clearByPrefix(LAYOUT.dataKeyPrefix(namespace));
        LOGGER.debug("[{}]-{}-{}", "Redis中央缓存", "清理缓存块",
                "ns=" + namespace + " prefix=" + LAYOUT.dataKeyPrefix(namespace));
    }
}
