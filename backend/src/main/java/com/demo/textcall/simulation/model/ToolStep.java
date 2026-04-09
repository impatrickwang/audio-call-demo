package com.demo.textcall.simulation.model;

public record ToolStep(
        String toolName,
        long delayMs,
        String result
) implements Step {}
