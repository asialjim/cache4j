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

package com.asialjim.cache4j.spring;

import lombok.Data;
import lombok.Getter;

import java.util.Objects;

/**
 * "确认不存在"的哨兵对象。
 *
 * <p>{@code cache4j-central} 用 {@code value == null} 表示负副本，但 Redis 的
 * {@code GET} 也用"没有这个 key"表示缺失——两者在存储层撞在一起就分不清了。
 * 所以负副本要写一个<strong>能被序列化器正常往返</strong>的标记值。</p>
 *
 * <h2>为什么不用字节前缀</h2>
 * <p>在值前面加一个 {@code 0x01} 标记看起来更省事，但那会直接破坏
 * {@code RedisTemplate} 的序列化器：Jackson 解码时遇到前导 {@code 0x01} 立刻报错，
 * 而且存进去的东西不再是"用户配置的序列化器产出的格式"，用 {@code redis-cli}
 * 看到的也不是他以为的样子。</p>
 *
 * <h2>三个必须满足的条件（每一条都踩过坑）</h2>
 * <table border="1">
 *   <caption>序列化往返的三道关</caption>
 *   <tr><th>条件</th><th>不满足会怎样</th></tr>
 *   <tr><td><strong>必须有属性</strong></td>
 *       <td>空对象会触发 Jackson 的 {@code FAIL_ON_EMPTY_BEANS}：
 *           <em>No serializer found for class ... and no properties discovered</em></td></tr>
 *   <tr><td><strong>不能是 {@code final}</strong></td>
 *       <td>{@code activateDefaultTyping(NON_FINAL)} 不会为 final 类写入类型信息，
 *           反序列化只能得到 {@code LinkedHashMap}，{@code instanceof} 判定必然失败</td></tr>
 *   <tr><td><strong>必须有可访问的无参构造</strong></td>
 *       <td>私有构造会让 Jackson 无法实例化，反序列化直接抛异常</td></tr>
 * </table>
 *
 * <p>三条里任意一条不满足，负副本就会静默失效——不报错，只表现为"空值缓存好像没起作用"，
 * 数据源却在被穿透打。所以这个类看着简单，其实是整套防穿透链路的支点。</p>
 *
 * <p>{@link #INSTANCE} 只是写路径上复用的一份，<strong>读路径不要依赖"反序列化得到的就是它"</strong>——
 * Jackson 会构造新实例。判定一律用 {@code instanceof}，不要用 {@code ==}。</p>
 *
 * @author Asial Jim
 */
@Data
public class NegativeSentinel4j {

    /**
     * 标记字段。
     *
     * <p>它存在的唯一目的是让这个类<strong>不是空对象</strong>，从而能通过 Jackson 的
     * 空 bean 检查。值本身不参与任何判断。</p>
     */
    private String marker = "cache4j-negative";

    /**
     * 写路径复用的一份。
     *
     * <p>反序列化会创建新实例，所以判定用 {@code instanceof} 而不是 {@code ==}。</p>
     */
    public static final NegativeSentinel4j INSTANCE = new NegativeSentinel4j();

    /**
     * 供反序列化使用的无参构造。
     *
     * <p>必须存在且可访问：Jackson 还原一个对象时要先把它 new 出来再填属性，
     * 只有私有构造的话会直接失败。</p>
     *
     * <p>反过来，这个类也<b>不能</b>是 {@code final}——{@code final} 类不会写出类型信息，
     * 读回来只是个 {@code LinkedHashMap}，{@code instanceof} 判不出来，
     * <b>防穿透随之静默失效</b>。这三个条件（有属性、非 final、有公开无参构造）
     * 缺任何一个都会让负副本无法往返。</p>
     */
    public NegativeSentinel4j() {
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof NegativeSentinel4j that)) {
            return false;
        }
        return Objects.equals(marker, that.marker);
    }

    @Override
    public int hashCode() {
        return Objects.hash(marker);
    }

    @Override
    public String toString() {
        return "cache4j-negative";
    }
}
