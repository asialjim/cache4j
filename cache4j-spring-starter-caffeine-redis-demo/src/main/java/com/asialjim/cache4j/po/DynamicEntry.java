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

package com.asialjim.cache4j.po;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 动态缓存的演示实体：只有热点才进本地。
 *
 * <p>适用于访问分布极不均匀的数据——少数 key 吃掉绝大多数流量。</p>
 */
@Data
@Table("dynamic_entry")
public class DynamicEntry implements Serializable {

    @Id(keyType = KeyType.Auto)
    private Long id;

    private String name;

    private String payload;

    private LocalDateTime createdAt;
}
