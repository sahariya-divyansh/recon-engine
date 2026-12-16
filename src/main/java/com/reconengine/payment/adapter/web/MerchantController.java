package com.reconengine.payment.adapter.web;

import com.reconengine.payment.application.MerchantService;
import com.reconengine.payment.domain.Merchant;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/merchants")
class MerchantController {

    private final MerchantService merchants;

    MerchantController(MerchantService merchants) {
        this.merchants = merchants;
    }

    record RegisterMerchantRequest(
            @NotBlank @jakarta.validation.constraints.Pattern(regexp = "^[A-Z0-9_]{3,32}$")
            String id,

            @NotBlank String name,
            @NotBlank String vpa,
            @PositiveOrZero @Max(1000) int mdrBps) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Merchant register(@Valid @RequestBody RegisterMerchantRequest request) {
        return merchants.register(new Merchant(request.id(), request.name(), request.vpa(), request.mdrBps()));
    }

    @GetMapping
    List<Merchant> list() {
        return merchants.list();
    }

    @GetMapping("/{id}")
    Merchant get(@PathVariable String id) {
        return merchants.get(id);
    }
}
