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

package com.asialjim.cache4j.central;

import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.level.CentralCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import lombok.extern.slf4j.Slf4j;

/**
 * "没有中央缓存"的占位实现。
 *
 * <p>纯本地缓存是<strong>合法部署形态</strong>（单机服务、离线环境、只做进程内加速），
 * 此时装配链不该到处判空——给它一个什么都不做的实现，读一律 {@code Miss}、
 * 写与删一律忽略。</p>
 *
 * <h2>为什么日志在构造时打一次，而不是每次操作都打</h2>
 * <p>每个操作都 {@code warn} 的话，一个 QPS 上千的服务会在几秒内把日志刷爆，
 * 而信息量只有一句话。构造时打一次 {@code warn} 说明"当前是纯本地模式"，
 * 之后的每次调用走 {@code debug}——需要细节时开 debug 就有，不需要时零噪音。</p>
 *
 * @param <V> 值类型
 * @author Asial Jim
 */
@Slf4j
public class UnUsableCentralCache4j<V> extends AbstractCentralCache4j<V> {

    private final CacheStrategy strategy;

    /**
     * 提供一个"什么都做不了"的中央缓存工厂。
     *
     * <p>用在<b>没有配置中央</b>的场景：本地单机跑、或者只想用本地缓存。
     * 返回的实例每个方法都只记一条日志然后当作未命中/忽略，
     * 上层拿到的行为等价于"中央不存在"，但<b>不需要在调用方到处判空</b>。</p>
     *
     * <p>这是刻意选择的空对象模式而不是 {@code null}：让"没中央"和"中央故障"
     * 走同一条代码路径，少一类分支就少一类空指针。</p>
     *
     * @return 中央缓存工厂
     */
    public static CentralCache4j.Provider provider() {
        return UnUsableCentralCache4j::new;
    }

    public UnUsableCentralCache4j(CacheStrategy strategy) {
        this.strategy = strategy;
        log.warn("[{}]-{}-{}", "中央缓存", "装配",
                "未提供中央缓存，namespace=" + (strategy == null ? "?" : strategy.namespace())
                        + " 将以纯本地模式运行");
    }

    @Override
    protected Lookup<V> readRaw(Cache4jKey key, CacheStrategy strategy) {
        log.debug("[{}]-{}-{}", "中央缓存", "读RAW", "未提供中央缓存，返回 Miss");
        return Lookup.miss();
    }

    @Override
    protected long writeRaw(Cache4jKey key, V value, long ttlSeconds, CacheStrategy strategy) {
        log.debug("[{}]-{}-{}", "中央缓存", "写RAW", "未提供中央缓存，忽略");
        // 返回 0 = "没有产生版本"。上层据此不会更新本地副本，
        // 与"中央写失败"走同一条路径——没中央时本地也不该留副本。
        return 0L;
    }

    @Override
    protected Lookup<V> writeIfAbsentRaw(Cache4jKey key, V value, long ttlSeconds, CacheStrategy strategy) {
        log.debug("[{}]-{}-{}", "中央缓存", "条件写RAW", "未提供中央缓存，忽略");
        // 没有中央就没有"已存在"这个概念
        return Lookup.miss();
    }

    @Override
    protected void deleteRaw(Cache4jKey key, CacheStrategy strategy) {
        log.debug("[{}]-{}-{}", "中央缓存", "删RAW", "未提供中央缓存，忽略");
    }

    @Override
    protected void deleteNamespace(String namespace, CacheStrategy strategy) {
        log.debug("[{}]-{}-{}", "中央缓存", "清理缓存块", "未提供中央缓存，忽略");
    }

    @Override
    public CacheStrategy getCacheStrategy() {
        return this.strategy;
    }
}
