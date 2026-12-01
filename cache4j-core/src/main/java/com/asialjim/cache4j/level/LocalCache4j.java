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

import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.StrategyCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * 本地缓存层：进程内的那一份副本。
 *
 * <h2>它的 key 是 {@link Cache4jKey} 而不是业务 key</h2>
 * <p>上层已经把业务 key 编码过、并附上了版本读取器。本地层据此拼出
 * {@code localKey}，再落到具体容器（{@code BoundedMap4j} 或 Caffeine）。</p>
 *
 * <h2>两个回填入口，语义不同</h2>
 * <ul>
 *   <li>{@link #put} —— 普通写，版本要自己想办法（查版本表或从 key 上取）；</li>
 *   <li>{@link #putWithRevision} —— 调用方刚从中央拿到的版本，值与版本同源，不会错位。</li>
 * </ul>
 *
 * <h2>为什么还要有一个 {@code getWithRevision}</h2>
 * <p>{@link #get} 的 loader 返回裸值，拿不到版本；而本地回填写入副本时要知道"是哪一版"。
 * 所以另开一个 loader 为 {@code Supplier<Lookup<V>>} 的变体，让中央的版本能流进来。
 * 两个方法签名擦除后相同，无法重载，只能不同名。</p>
 *
 * <h2>三种实现</h2>
 * <p>{@link NoneLocalCache4j}（不存）、{@link StaticLocalCache4j}（全量存）、
 * {@link DynamicLocalCache4j}（只存热点）。后两者还兼任
 * {@code Cache4jKeyVersionDetector}——因为对账要拿本地版本表与中央比对，
 * 版本表就挂在这些实现上。</p>
 *
 * @param <V> 值类型
 * @author Asial Jim
 */
public interface LocalCache4j<V> extends StrategyCache4j<Cache4jKey, V> {

    /**
     * 用<b>指定的版本</b>写入本地。
     *
     * <h2>与普通 put 的差别</h2>
     * <p>普通 {@code put} 的版本要自己找（查版本表、或从 key 上带），而本方法的版本是
     * 调用方<b>刚从中央拿到的</b>——写中央与写本地用同一个版本，两者天然一致，
     * 不会出现"旧值配新版本"这种对账时看不出来的错位。</p>
     *
     * <h2>写不写、写什么，由策略自己决定</h2>
     * <table border="1">
     *   <caption>三种策略的行为</caption>
     *   <tr><th>策略</th><th>版本表</th><th>本地副本</th></tr>
     *   <tr><td>{@code NONE}</td><td>不写</td><td>不写</td></tr>
     *   <tr><td>{@code STATIC}</td><td>写</td><td>写</td></tr>
     *   <tr><td>{@code DYNAMIC}</td><td>该 key 已热才写</td><td>该 key 已热才写</td></tr>
     * </table>
     *
     * <p>这个判断放在本地实现里而不是编排层：编排层只知道"写完要更新本地"，
     * 至于某个策略具体该怎么更新，那是策略自己的知识。</p>
     *
     * <p>{@code NONE} 连版本表都不写——它本来就不参与版本对账，
     * 写一张永远用不上的表只是白白占内存。</p>
     *
     * @param key      key
     * @param value    值；{@code null} 表示"确认不存在"
     * @param revision 中央写入产生的版本号
     * @param strategy 策略
     */
    default void putWithRevision(Cache4jKey key, V value, long revision, CacheStrategy strategy) {
        // 默认不实现：NONE 这类不存副本的实现天然落到这里
    }

    /**
     * 读，回源时把版本一起收下。
     *
     * <h2>为什么回源通道要带版本</h2>
     * <p>本地回填写入的副本必须记住"是哪一版"，否则对账时无从判断新鲜度。
     * 版本有两个来源：中央的读（{@code Lookup}）与中央的写（返回值）。
     * 回源是一次读->写的过程，版本应当由<b>提供回源的那一方</b>传下来——
     * 只有它知道这次读到的值对应哪一版。</p>
     *
     * <h2>版本缺失时怎么办</h2>
     * <p>{@code Lookup.Hit} 的 {@code version} 允许为 {@code null}，表示调用方也不知道版本
     * （比如业务自己传了个 loader）。这时实现方退回"自己想办法算版本"的老路，
     * 而不是凭空编一个——编出来的版本会让对账彻底失去意义。</p>
     *
     * @param key      key
     * @param valueLoader 回源动作，返回带版本的三态结果
     * @param strategy 策略
     * @return 回源结果
     */
    default Lookup<V> getWithRevision(Cache4jKey key, Supplier<Lookup<V>> valueLoader, CacheStrategy strategy) {
        return get(key, () -> Optional.ofNullable(valueLoader).map(Supplier::get).flatMap(Lookup::optional).orElse(null), strategy);
    }
}