package com.demo.textcall.controller;

import com.demo.textcall.observability.MetricsStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/metrics")
public class MetricsController {

    private final MetricsStore metricsStore;

    public MetricsController(MetricsStore metricsStore) {
        this.metricsStore = metricsStore;
    }

    @GetMapping("/overview")
    public ResponseEntity<Map<String, Object>> overview(
            @RequestParam(required = false) Long from,
            @RequestParam(required = false) Long to,
            @RequestParam(required = false) String agentId,
            @RequestParam(required = false) String modelName,
            @RequestParam(required = false) String toolName) {
        return ResponseEntity.ok(metricsStore.getOverview(from, to, agentId, modelName, toolName));
    }

    @GetMapping("/series")
    public ResponseEntity<Map<String, Object>> series(
            @RequestParam String name,
            @RequestParam(required = false) Long from,
            @RequestParam(required = false) Long to,
            @RequestParam(required = false) String agentId,
            @RequestParam(required = false) String modelName,
            @RequestParam(required = false) String toolName,
            @RequestParam(required = false, defaultValue = "10000") long interval) {
        List<Map<String, Object>> data = metricsStore.getSeries(name, from, to, agentId, modelName, toolName, interval);
        return ResponseEntity.ok(Map.of(
                "name", name,
                "unit", inferUnit(name),
                "series", data
        ));
    }

    @GetMapping("/names")
    public ResponseEntity<List<String>> names() {
        return ResponseEntity.ok(metricsStore.getMetricNames());
    }

    private String inferUnit(String name) {
        if (name.endsWith("_ms")) return "ms";
        if (name.endsWith("_rate")) return "tokens/s";
        if (name.endsWith("_ratio")) return "ratio";
        return "count";
    }
}
