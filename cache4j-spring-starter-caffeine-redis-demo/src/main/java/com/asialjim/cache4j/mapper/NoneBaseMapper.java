package com.asialjim.cache4j.mapper;

import com.asialjim.cache4j.po.NoneEntry;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 无本地缓存实体的数据访问。
 */
@Mapper
public interface NoneBaseMapper extends BaseMapper<NoneEntry> {
}
