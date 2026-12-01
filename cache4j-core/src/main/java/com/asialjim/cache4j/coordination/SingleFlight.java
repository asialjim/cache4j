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

import com.asialjim.cache4j.Lookup;

import java.util.function.Supplier;

/**
 * 合并同一个 key 上的重复加载请求。
 *
 * <h2>它解决的问题：缓存击穿</h2>
 * <p>热点 key 失效的那一瞬间，并发的 N 个读请求会同时未命中，然后各自去回源。
 * 回源往往是最贵的一步（一次 SQL、一次远程调用），N 份完全相同的结果被算 N 次，
 * 数据源在那一刻承受的正是它最不该承受的峰值。</p>
 *
 * <p>本接口做的事很单纯：<b>同一个 key 只让一个调用方执行 loader，其余调用方
 * 直接复用它的结果</b>。</p>
 *
 * <h2>为什么不是"加锁"</h2>
 * <p>锁保护的是数据结构（{@code BoundedMap4j.put} 里已经有 {@code synchronized}），
 * 它保证并发写不会写坏那个 map，但 N 个线程照样会依次穿过未命中分支、各查一次数据源。
 * 加锁解决的是"并发安全"，这里要解决的是"重复计算"，是两件事。</p>
 *
 * <p>本接口的实现<b>不应该</b>用一把全局锁：那会把所有 key 串行化，把"合并同一 key"
 * 的成本转嫁成"不同 key 也互相阻塞"，比不合并更糟。</p>
 *
 * <h2>为什么不做跨节点合并</h2>
 * <p>中央缓存是跨进程的，能做到跨节点单飞只有分布式锁一条路。但那要额外回答
 * "占位 TTL 多长""持锁节点崩了怎么办""中央不可用时降级成完全没有防护"，
 * 代价明显高过收益。所以这里的目标是<b>节点内合并</b>：把 N 次回源压到 1 次，
 * 已经拿走了绝大部分收益。</p>
 *
 * @param <K> key 类型
 * @param <V> 值类型
 * @author Asial Jim
 */
public interface SingleFlight<K, V> {

    /**
     * 保证同一个 key 只执行一次 loader。
     *
     * <p>调用方分两类：</p>
     * <ul>
     *   <li><b>抢占成功</b>：真正执行 {@code loader}，把结果广播给所有等待者；</li>
     *   <li><b>抢占失败</b>：不执行 loader，等待并复用抢占者的结果。</li>
     * </ul>
     *
     * <p>返回 {@link Lookup} 而不是裸值或 {@code Optional}：回源有三种结论——
     * 查到值、确认不存在、以及压根没查（被跳过），{@code Optional} 只能表达两种。
     * 而"确认不存在"恰恰要用来写负副本防穿透，不能和"没结果"混为一谈。</p>
     *
     * <p>loader 抛出的异常会原样传播给<b>所有</b>等待者，且不会被记住——
     * 下一个请求会重新尝试，不会因为一次偶发失败让这个 key 在一段时间内恒失败。</p>
     *
     * @param key    合并维度，通常是中央缓存 key
     * @param loader 真正的加载动作
     * @return 加载结果；空表示"确认不存在"
     */
    Lookup<V> once(K key, Supplier<Lookup<V>> loader);
}
