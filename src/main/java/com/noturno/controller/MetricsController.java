package com.noturno.controller;

import com.noturno.service.MetricsService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Metricas de execucao em memoria (contadores do chat/agent). */
@RestController
@RequestMapping("/metrics")
public class MetricsController {

    private final MetricsService metrics;

    public MetricsController(MetricsService metrics) {
        this.metrics = metrics;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> snapshot() {
        return ResponseEntity.ok(metrics.snapshot());
    }
}
