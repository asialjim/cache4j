package com.asialjim.cache4j.mapper;

import com.asialjim.cache4j.po.StaticEntry;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 静态缓存实体的数据访问。
 */
@Mapper
public interface StaticBaseMapper extends BaseMapper<StaticEntry> {
}
