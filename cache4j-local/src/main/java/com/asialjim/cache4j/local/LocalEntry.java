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

package com.asialjim.cache4j.local;

/**
 * 本地副本。
 *
 * @param version  写入时的中央版本；对账时与中央当前版本比对，不等即失效
 * @param expireAt 过期时刻（<strong>毫秒时间戳</strong>）；{@link Long#MAX_VALUE} 表示不过期
 * @param value    值；{@code null} 表示"确认不存在"的负副本
 * @param <V>      值类型
 * @author Asial Jim
 */
public record LocalEntry<V>(long version, long expireAt, V value) {

    /**
     * 是否是负副本，即"确认不存在"的标记。
     *
     * <p>用 {@code value == null} 判定，而不是单独的布尔字段：两者表达的是同一件事，
     * 多一个字段就多一处可能与 {@code value} 不一致的地方。</p>
     *
     * <p>负副本的作用是挡穿透——数据确实不存在时也留一条短命记录，
     * 免得每次请求都穿透到数据源。它的 TTL 显著短于正副本，
     * 因为"不存在"这个结论很容易过时（刚注册的用户、刚上架的商品）。</p>
     *
     * @return {@code true} 表示这是负副本
     */
    public boolean negative() {
        return value == null;
    }

    /**
     * 是否已过期。
     *
     * <h2>{@code expireAt == Long.MAX_VALUE} 表示永不过期</h2>
     * <p>这不是"很久以后"的近似写法，而是一个<b>明确的哨兵值</b>：策略里配了
     * "不过期"时 {@code CacheStrategy.expireAt} 就返回它。所以这里必须先把它排除掉，
     * 否则一个永不过期的副本会在某个时刻被算成过期。</p>
     *
     * <h2>边界：严格大于才算过期</h2>
     * <p>{@code nowMillis > expireAt}，所以恰好等于过期时刻的那一毫秒仍然有效。
     * 这个方向是保守的——宁可多用一会儿旧值，也不提前把它判死。</p>
     *
     * <h2>单位是毫秒</h2>
     * <p>注意策略里的 TTL 配置是<b>秒</b>，而本字段是<b>毫秒时间戳</b>。
     * 两者在 {@code CacheStrategy.expireAt} 里已经换算好，这里不要再动。</p>
     *
     * @param nowMillis 当前时刻（毫秒时间戳）
     * @return {@code true} 表示已过期
     */
    public boolean expired(long nowMillis) {
        return expireAt != Long.MAX_VALUE && nowMillis > expireAt;
    }
}
