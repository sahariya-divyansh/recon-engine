package com.reconengine.recon.adapter.web;

import com.reconengine.recon.application.BreakService;
import com.reconengine.recon.application.port.BreakStore.AuditRecord;
import com.reconengine.recon.domain.Break;
import com.reconengine.recon.domain.BreakStatus;
import com.reconengine.recon.domain.BreakType;
import com.reconengine.recon.domain.ManualAction;
import com.reconengine.recon.domain.ResolutionProposal;
import com.reconengine.shared.web.Page;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequestMapping("/api/v1/breaks")
class BreakController {

    private final BreakService breaks;

    BreakController(BreakService breaks) {
        this.breaks = breaks;
    }

    record ProposeRequest(
            @NotNull ManualAction action,
            @NotBlank @Size(max = 1000) String note) {}

    record DecisionRequest(@Size(max = 1000) String note) {}

    @GetMapping
    Page<Break> list(
            @RequestParam(required = false) BreakStatus status,
            @RequestParam(required = false) BreakType type,
            @RequestParam(required = false) Long cursor,
            @RequestParam(defaultValue = "50") @Min(1) @Max(500) int limit) {
        return breaks.list(status, type, cursor, limit);
    }

    @GetMapping("/{id}")
    Break get(@PathVariable long id) {
        return breaks.get(id);
    }

    @GetMapping("/{id}/history")
    List<AuditRecord> history(@PathVariable long id) {
        return breaks.history(id);
    }

    @GetMapping("/{id}/resolutions")
    List<ResolutionProposal> proposals(@PathVariable long id) {
        return breaks.proposals(id);
    }

    @PostMapping("/{id}/resolutions")
    @ResponseStatus(HttpStatus.CREATED)
    ResolutionProposal propose(@PathVariable long id, @Valid @RequestBody ProposeRequest request) {
        return breaks.propose(id, request.action(), request.note());
    }

    @PostMapping("/{id}/resolutions/{proposalId}/approve")
    Break approve(@PathVariable long id, @PathVariable long proposalId, @Valid @RequestBody DecisionRequest request) {
        return breaks.approve(id, proposalId, request.note());
    }

    @PostMapping("/{id}/resolutions/{proposalId}/reject")
    Break reject(@PathVariable long id, @PathVariable long proposalId, @Valid @RequestBody DecisionRequest request) {
        return breaks.reject(id, proposalId, request.note());
    }
}
