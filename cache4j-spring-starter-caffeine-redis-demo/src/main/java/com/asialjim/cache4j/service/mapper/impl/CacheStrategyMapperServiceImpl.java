package com.asialjim.cache4j.service.mapper.impl;

import com.asialjim.cache4j.mapper.CacheStrategyMapper;
import com.asialjim.cache4j.po.CacheStrategyEntity;
import com.asialjim.cache4j.service.mapper.CacheStrategyMapperService;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import org.springframework.stereotype.Repository;

@Repository
public class CacheStrategyMapperServiceImpl
        extends ServiceImpl<CacheStrategyMapper, CacheStrategyEntity>
        implements CacheStrategyMapperService {
}
