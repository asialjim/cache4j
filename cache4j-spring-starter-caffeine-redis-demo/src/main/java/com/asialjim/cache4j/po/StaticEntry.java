package com.asialjim.cache4j.po;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 静态缓存的演示实体：本地缓存全量保存。
 *
 * <p>适用于 key 基数可控、每条都会被访问的数据。</p>
 */
@Data
@Table("static_entry")
public class StaticEntry implements Serializable {

    @Id(keyType = KeyType.Auto)
    private Long id;

    private String name;

    private String payload;

    private LocalDateTime createdAt;
}
