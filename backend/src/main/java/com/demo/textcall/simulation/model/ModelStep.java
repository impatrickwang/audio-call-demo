package com.demo.textcall.simulation.model;

import java.util.List;

public record ModelStep(
        String modelName,
        List<String> tokens,
        long firstTokenDelayMs,
        long tokenIntervalMs
) implements Step {}
