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

package com.asialjim.cache4j.mapper;

import com.asialjim.cache4j.po.DynamicEntry;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 动态缓存演示实体的数据访问。
 *
 * <p>对应缓存 namespace demo:dynamic，缓存行为由策略表里该 namespace 的那一行决定；
 * 建表与种子数据见 db/schema.sql。</p>
 *
 * <p>这里刻意不做任何缓存处理：缓存由 @Cacheable 在服务层织入，
 * 数据访问层保持纯粹，测起来不需要额外搭缓存环境。</p>
 */
@Mapper
public interface DynamicBaseMapper extends BaseMapper<DynamicEntry> {
}
