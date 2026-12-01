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

package com.asialjim.cache4j.level;

import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.strategy.CacheStrategy;

import java.util.function.Supplier;

import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.StrategyCache4j;

/**
 * 中央缓存层：跨节点共享的那一份权威副本。
 *
 * <h2>它同时是版本的产生者</h2>
 * <p>中央不只存数据，还为每条数据维护版本号（存在每 namespace 的 {@code __rev} HASH 里，
 * 与过期时刻一起）。写入时版本自增，本地据此判断副本是否还新鲜。版本用中央时钟打底，
 * 比较只看"相不相等"，因此不需要各节点时钟同步。</p>
 *
 * <h2>四个关键操作</h2>
 * <ul>
 *   <li>{@link #lookup} —— 只读，不回源；</li>
 *   <li>{@code get} —— 未命中时回源，并把写入产生的版本一起带出来；</li>
 *   <li>{@code putAndGetRevision} —— 无条件写，返回版本（供本地副本使用）；</li>
 *   <li>{@link #putIfAbsent} —— 条件写，判定与写入在存储侧一次完成。</li>
 * </ul>
 *
 * <h2>请求合并在这里</h2>
 * <p>{@code get} 的回源路径走单飞：同一个 key 只有一个线程真正去数据源，其余复用它的结果。
 * 放在中央层而不是本地层，是因为本地读是内存操作、不值得合并；
 * 而"中央 miss + 回源"这一段的代价值得。</p>
 *
 * <h2>实例由 {@link Provider} 按策略创建</h2>
 * <p>一个 namespace 一个实例，所以单飞表、版本表都天然只含本 namespace 的 key。</p>
 *
 * @param <V> 值类型
 * @author Asial Jim
 */
public interface CentralCache4j<V> extends StrategyCache4j<Cache4jKey, V> {

    /**
     * 同步写入中央，并返回这次写入产生的版本号。
     *
     * <h2>为什么写要返回版本</h2>
     * <p>写本地副本时必须知道"这份值是哪一版"。如果写完再单独去查一次版本，
     * 中间可能已被别的节点写入了更新的版本——本地就会拿着旧值配新版本，
     * 对账时自认为是对的，直到下一个周期才发现。</p>
     *
     * <p>让写入本身返回版本，是保证"值与其版本同源"的唯一办法。</p>
     *
     * <h2>为什么它一定同步</h2>
     * <p>"拿到版本"这个需求本身就是同步的：异步写只返回一个未来，调用方此刻
     * 并不知道最终落下去的是哪一版。所以本方法固定走同步写路径，
     * 需要异步优化的场景用 {@code put}。</p>
     *
     * @param key      key
     * @param value    值；{@code null} 表示"确认不存在"
     * @param strategy 策略
     * @return 写入产生的版本号；{@code 0} 表示中央不可用、已按 failOpen 降级
     */
    long putAndGetRevision(Cache4jKey key, V value, CacheStrategy strategy);

    /**
     * 读，未命中时回源，并把这次写入产生的版本一起带出来。
     *
     * <p>回源本身是一次读->写：查不到就去数据源取，取到了写回中央，写入会产生版本。
     * 这个版本必须传出去——上层要拿它写本地副本，"值与版本同源"，对账才有可靠依据。</p>
     *
     * <p>并发下走请求合并：同一个 key 只有一个线程回源，其余复用它的结果。</p>
     *
     * @param key         key
     * @param valueLoader 回源动作；{@code null} 表示不许回源
     * @param strategy    策略
     * @return 三态结果，命中时带版本
     */
    @Override
    Lookup<V> get(Cache4jKey key, Supplier<V> valueLoader, CacheStrategy strategy);

    /**
     * 仅当 key 不存在时写入。
     *
     * <p>"判定不存在"与"写入"在存储侧一次完成——这是本方法存在的全部理由。
     * 用 {@code lookup} 加 {@code put} 拼出来是<b>错的</b>：两个线程可能都判定为不存在，
     * 于是都写入，后者静默覆盖前者。{@code putIfAbsent} 的语义是"我是第一个"，
     * 而不是"我检查时看起来没有人"。</p>
     *
     * @param key      key
     * @param value    值
     * @param strategy 策略
     * @return 写入成功返回 {@link Lookup#miss()}（没有旧值）；已存在返回已有的那份；
     * 存储不可用且按 failOpen 降级时也返回 {@code miss}
     */
    Lookup<V> putIfAbsent(Cache4jKey key, V value, CacheStrategy strategy);

    /**
     * 动态本地缓存生产商
     */
    @FunctionalInterface
    interface Provider {
        <V> CentralCache4j<V> provide(CacheStrategy strategy);
    }

}
