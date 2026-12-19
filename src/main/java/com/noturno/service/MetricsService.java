package com.noturno.service;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/** Contadores simples de observabilidade (em memoria). */
@Service
public class MetricsService {

    private final ConcurrentHashMap<String, LongAdder> counters = new ConcurrentHashMap<String, LongAdder>();
    private final long startedAt = System.currentTimeMillis();

    public void inc(String name) {
        if (name == null || name.trim().isEmpty()) return;
        counters.computeIfAbsent(name, k -> new LongAdder()).increment();
    }

    public long get(String name) {
        LongAdder adder = counters.get(name);
        return adder == null ? 0L : adder.longValue();
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        List<String> keys = new ArrayList<String>(counters.keySet());
        Collections.sort(keys);
        for (String key : keys) {
            out.put(key, counters.get(key).longValue());
        }
        out.put("uptimeSeconds", (System.currentTimeMillis() - startedAt) / 1000);
        return out;
    }
}
