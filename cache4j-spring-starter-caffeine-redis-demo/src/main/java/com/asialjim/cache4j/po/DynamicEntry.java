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
