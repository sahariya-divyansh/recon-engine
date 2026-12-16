package com.reconengine.recon.adapter.web;

import com.reconengine.recon.application.ReconRunService;
import com.reconengine.shared.jobs.JobRun;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/recon/runs")
class ReconRunController {

    private final ReconRunService runs;

    ReconRunController(ReconRunService runs) {
        this.runs = runs;
    }

    record StartRunRequest(@NotNull LocalDate businessDate) {}

    /**
     * Starts a run in the background (202) or, with {@code wait=true}, runs it to completion (200). Returns
     * 409 if a run is already in progress anywhere in the cluster.
     */
    @PostMapping
    ResponseEntity<JobRun> start(
            @Valid @RequestBody StartRunRequest request, @RequestParam(defaultValue = "false") boolean wait) {
        if (wait) {
            return ResponseEntity.ok(runs.run(request.businessDate()));
        }
        JobRun run = runs.submit(request.businessDate());
        return ResponseEntity.accepted()
                .location(URI.create("/api/v1/recon/runs?businessDate=" + request.businessDate()))
                .body(run);
    }

    @GetMapping
    List<JobRun> history(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate businessDate) {
        return runs.history(businessDate);
    }
}
