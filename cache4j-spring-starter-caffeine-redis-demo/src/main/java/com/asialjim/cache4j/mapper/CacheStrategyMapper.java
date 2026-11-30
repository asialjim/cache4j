package com.asialjim.cache4j.mapper;

import com.asialjim.cache4j.po.CacheStrategyEntity;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 缓存策略表的数据访问。
 */
@Mapper
public interface CacheStrategyMapper extends BaseMapper<CacheStrategyEntity> {
}
