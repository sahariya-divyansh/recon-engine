package com.reconengine.ledger.adapter.web;

import com.reconengine.ledger.application.LedgerService;
import com.reconengine.ledger.application.LedgerService.TrialBalance;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ledger")
class LedgerController {

    private final LedgerService ledger;

    LedgerController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @GetMapping("/trial-balance")
    TrialBalance trialBalance() {
        return ledger.trialBalance();
    }
}
