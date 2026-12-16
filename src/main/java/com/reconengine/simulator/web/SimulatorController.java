package com.reconengine.simulator.web;

import com.reconengine.simulator.scenario.GeneratedDay;
import com.reconengine.simulator.scenario.ScenarioGenerator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Generates a realistic business day of data for demos and load tests. Admin only. */
@RestController
@RequestMapping("/api/v1/simulator")
class SimulatorController {

    private final ScenarioGenerator generator;

    SimulatorController(ScenarioGenerator generator) {
        this.generator = generator;
    }

    record GenerateDayRequest(
            @NotNull LocalDate businessDate,
            @Min(1) @Max(5_000_000) int transactions,
            Long seed) {}

    @PostMapping("/days")
    @ResponseStatus(HttpStatus.CREATED)
    GeneratedDay generate(@Valid @RequestBody GenerateDayRequest request) {
        long seed = request.seed() == null ? System.nanoTime() : request.seed();
        return generator
                .generate(request.businessDate(), request.transactions(), seed)
                .withoutGroundTruth();
    }
}
