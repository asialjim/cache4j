package com.asialjim.cache4j.mapper;

import com.asialjim.cache4j.po.DynamicEntry;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 动态缓存实体的数据访问。
 */
@Mapper
public interface DynamicBaseMapper extends BaseMapper<DynamicEntry> {
}
