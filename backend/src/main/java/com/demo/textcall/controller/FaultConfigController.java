package com.demo.textcall.controller;

import com.demo.textcall.core.model.FaultConfig;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.concurrent.atomic.AtomicReference;

@RestController
@RequestMapping("/api/fault-config")
public class FaultConfigController {

    private final AtomicReference<FaultConfig> faultConfigHolder;

    public FaultConfigController(AtomicReference<FaultConfig> faultConfigHolder) {
        this.faultConfigHolder = faultConfigHolder;
    }

    @GetMapping
    public ResponseEntity<FaultConfig> get() {
        return ResponseEntity.ok(faultConfigHolder.get());
    }

    @PutMapping
    public ResponseEntity<FaultConfig> update(@RequestBody FaultConfig config) {
        faultConfigHolder.set(config);
        return ResponseEntity.ok(config);
    }
}
