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

package com.asialjim.cache4j.coordination;

import lombok.extern.slf4j.Slf4j;

import com.asialjim.cache4j.Lookup;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * 进程内的 {@link SingleFlight}：用 {@code putIfAbsent} 抢占，等待者复用结果。
 *
 * <h2>为什么全程没有 synchronized</h2>
 * <p>合并请求靠的是 {@link ConcurrentHashMap#putIfAbsent} 的原子性——谁先放进占位谁执行
 * loader。用锁反而会把不同 key 也串起来：一把全局锁意味着 key A 的回源会挡住 key B 的读，
 * 那是拿一个更大的问题去换一个小问题。</p>
 *
 * <h2>三个容易漏掉的细节</h2>
 * <ol>
 *   <li><b>异常也要广播</b>：抢占者失败时用 {@code completeExceptionally} 让所有等待者
 *       收到同一个异常，而不是各自再试一次——后者等于把 N 次回源变成 N+1 次；</li>
 *   <li><b>移除要用两参 {@code remove(key, mine)}</b>：只有占位仍属于自己时才移除。
 *       用单参版会把"我完成之后别人刚放进去的新占位"一起删掉，等于给后续请求开了个后门；</li>
 *   <li><b>等待必须有超时</b>：抢占者若卡在数据源上不返回，无超时的等待会把所有并发请求
 *       一起拖住。超时后本次调用降级为"自己直接加载"，用一次重复回源换掉整条链路的拥堵。</li>
 * </ol>
 *
 * <h2>超时之后会发生什么</h2>
 * <p>等待者不再等，改为自己执行 loader。这一刻它退化成没有单飞的状态——这是刻意的取舍：
 * 单飞的目标是<b>省掉重复回源</b>，而不是<b>保证只回源一次</b>。当"只回源一次"要以
 * "阻塞所有请求"为代价时，就该放弃它。</p>
 *
 * @param <K> key 类型
 * @param <V> 值类型
 * @author Asial Jim
 */
@Slf4j
public final class LocalSingleFlight<K, V> implements SingleFlight<K, V> {

    /**
     * 默认的等待超时（毫秒）。
     *
     * <p>取值要明显大于"一次正常回源"的耗时，又要明显小于"用户能忍受的响应时间"。
     * 3 秒覆盖了绝大多数数据库与远程调用；再长就不如让请求直接失败了。</p>
     */
    public static final long DEFAULT_WAIT_TIMEOUT_MILLIS = 3_000L;

    /**
     * 正在加载中的 key。key 存在即表示"有人正在为它回源"。
     */
    private final ConcurrentHashMap<K, CompletableFuture<Lookup<V>>> inflight = new ConcurrentHashMap<>();

    /**
     * 等待他人结果的最长时间（毫秒）。
     */
    private final long waitTimeoutMillis;

    /**
     * 用默认等待超时（3 秒）构造。
     *
     * <p>3 秒覆盖了绝大多数数据库与远程调用，又明显短于"用户能忍受的响应时间"。
     * 业务方法可能跑得更久时应当显式传更大的值，否则等待者会提前降级、
     * 自己再执行一遍 loader。</p>
     */
    public LocalSingleFlight() {
        this(DEFAULT_WAIT_TIMEOUT_MILLIS);
    }

    /**
     * 指定等待超时。
     *
     * <p>这个值同时是"容忍重复执行"的阈值：等待超过它，等待者不再等，
     * 改为自己执行 loader。所以它本质上是在<b>"严格只执行一次"</b>与
     * <b>"绝不阻塞"</b>之间选平衡点——调大更接近前者，调小更接近后者。</p>
     *
     * <p>非正值会被换成默认值，而不是当成"永不超时"：永不超时意味着抢占者
     * 一旦卡死就会拖死所有等待者，这不该是能配出来的行为。</p>
     *
     * @param waitTimeoutMillis 等待上限（毫秒）；{@code <= 0} 时用默认值
     */
    public LocalSingleFlight(long waitTimeoutMillis) {
        this.waitTimeoutMillis = waitTimeoutMillis > 0L
                ? waitTimeoutMillis
                : DEFAULT_WAIT_TIMEOUT_MILLIS;
    }

    @Override
    public Lookup<V> once(K key, Supplier<Lookup<V>> loader) {
        if (key == null || loader == null) {
            return loader == null ? Lookup.miss() : loader.get();
        }

        CompletableFuture<Lookup<V>> mine = new CompletableFuture<>();
        CompletableFuture<Lookup<V>> existing = inflight.putIfAbsent(key, mine);
        if (existing != null) {
            // 抢占失败：别人已经在为这个 key 回源了，等它的结果即可
            Optional<Lookup<V>> shared = await(key, existing);
            //noinspection OptionalIsPresent
            if (shared.isPresent()) {
                return shared.get();
            }
            // 等待超时：降级为自己加载，用一次重复回源换掉整条链路的拥堵
            return loader.get();
        }

        try {
            Lookup<V> loaded = loader.get();
            mine.complete(loaded);
            return loaded;
        } catch (RuntimeException e) {
            // 异常广播给所有等待者，且不留存——下一个请求会重新尝试
            mine.completeExceptionally(e);
            throw e;
        } finally {
            // 两参移除：只删自己放进去的那个占位
            inflight.remove(key, mine);
        }
    }

    /**
     * 当前正在加载中的 key 数量（观测用）。
     *
     * <p>这个数字持续偏高说明回源慢或回源量大——前者该查数据源，
     * 后者说明缓存命中率出了问题。正常情况下它应该接近 0。</p>
     *
     * @return 在途数量
     */
    public int inflightCount() {
        return inflight.size();
    }

    /**
     * 等待他人的结果。
     *
     * @param key    key，仅用于日志
     * @param future 他人的占位
     * @return 结果；{@link Optional#empty()} 表示等待超时或抢占者失败
     */
    private Optional<Lookup<V>> await(K key, CompletableFuture<Lookup<V>> future) {
        try {
            return Optional.ofNullable(future.get(waitTimeoutMillis, TimeUnit.MILLISECONDS));
        } catch (TimeoutException e) {
            log.warn("[{}]-{}-{}", "请求合并", "等待超时",
                    "key=" + key + " 超过 " + waitTimeoutMillis + "ms，本次降级为独立加载");
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("[{}]-{}-{}", "请求合并", "等待被中断", "key=" + key + "，本次降级为独立加载");
            return Optional.empty();
        } catch (ExecutionException e) {
            // 抢占者失败：把同一个异常抛给等待者，而不是让它们各自再试一次
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new CompletionException(cause);
        }
    }
}
