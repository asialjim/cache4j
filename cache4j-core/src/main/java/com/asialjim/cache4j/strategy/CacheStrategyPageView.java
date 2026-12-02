package com.asialjim.cache4j.strategy;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

public record CacheStrategyPageView(
        int page,
        int size,
        int total,
        int pages,
        List<CacheStrategyProperty> value) implements Serializable {

    @Serial
    private static final long serialVersionUID = -6357792205561970227L;
}
