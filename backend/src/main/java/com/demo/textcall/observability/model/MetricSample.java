package com.demo.textcall.observability.model;

import java.util.Map;

public record MetricSample(String name, double value, Map<String, String> dims, long ts) {}
