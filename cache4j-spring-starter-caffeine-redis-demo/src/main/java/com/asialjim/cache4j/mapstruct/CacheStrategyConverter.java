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

package com.asialjim.cache4j.mapstruct;

import com.asialjim.cache4j.po.CacheStrategyEntity;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

/**
 * 策略实体与策略属性之间的映射，由 MapStruct 在编译期生成实现。
 *
 * <h2>为什么值得引入 MapStruct</h2>
 * <p>{@code CacheStrategyProperty} 有 36 个字段。手写这两个方向的转换意味着 72 处赋值，
 * 而这份代码最大的风险不是写错——是<b>以后加字段时忘了来这边补一行</b>。
 * 手写的话，漏掉的后果是"这个参数改了不生效"，而且没有任何报错。</p>
 *
 * <p>交给 MapStruct 之后，配合下面的 {@link ReportingPolicy#ERROR}，
 * 漏映射会<b>直接编译失败</b>。这就是"字段一对一"带来的最大收益：
 * 它把一类静默的运行时错误变成了编译期错误。</p>
 *
 * <h2>为什么不需要写 @Mapping</h2>
 * <p>两边的字段名、类型完全一致，MapStruct 按名字直接对拷，一行 {@code @Mapping} 都不用写。
 * 仅有的两处显式声明，是 {@code enabled} 与 {@code updatedAt}——它们是这张表作为
 * "配置存储"额外需要的运维字段，不属于策略属性本身。</p>
 *
 * <h2>单位</h2>
 * <p>所有时长字段在两边都是<b>秒</b>，因此这里<b>没有、也不该有</b>任何单位换算。
 * 换算逻辑一旦藏进映射层，就没人说得清"库里写 60 到底活了多久"。</p>
 */
@Mapper(
        componentModel = "spring",
        // 目标有字段没被映射 -> 编译失败。这是本类存在的核心价值，不要调低成 WARN。
        unmappedTargetPolicy = ReportingPolicy.ERROR,
        // 源多出来的字段（enabled / updatedAt）不告警：它们本来就不属于策略属性。
        unmappedSourcePolicy = ReportingPolicy.IGNORE
)
public interface CacheStrategyConverter {

    /**
     * 库里的行 → 策略属性。
     *
     * <p>{@code enabled} 与 {@code updatedAt} 在目标里没有对应字段，自动被忽略。</p>
     *
     * @param entity 库里的行
     * @return 策略属性
     */
    CacheStrategyProperty toProperty(CacheStrategyEntity entity);

    /**
     * 策略属性 → 库里的行。
     *
     * <p>两个运维字段在源里没有对应字段，必须显式忽略——否则
     * {@link ReportingPolicy#ERROR} 会让编译失败，这正是我们想要的提醒。</p>
     *
     * @param property 策略属性
     * @return 库里的行
     */
    @Mapping(target = "enabled", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    CacheStrategyEntity toEntity(CacheStrategyProperty property);
}
