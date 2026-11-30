package com.asialjim.cache4j.po;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 无本地缓存的演示实体：每次读都落到中央缓存。
 *
 * <p>适用于一致性要求高、但又不希望每次打数据库的数据。</p>
 */
@Data
@Table("none_entry")
public class NoneEntry implements Serializable {

    @Id(keyType = KeyType.Auto)
    private Long id;

    private String name;

    private String payload;

    private LocalDateTime createdAt;
}
