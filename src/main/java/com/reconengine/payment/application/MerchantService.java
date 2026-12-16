package com.reconengine.payment.application;

import com.reconengine.payment.application.port.MerchantStore;
import com.reconengine.payment.domain.Merchant;
import com.reconengine.shared.error.ConflictException;
import com.reconengine.shared.error.NotFoundException;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantService {

    private final MerchantStore merchants;

    public MerchantService(MerchantStore merchants) {
        this.merchants = merchants;
    }

    @Transactional
    public Merchant register(Merchant merchant) {
        if (merchants.find(merchant.id()).isPresent()) {
            throw new ConflictException("Merchant " + merchant.id() + " already exists");
        }
        merchants.insert(merchant);
        return merchant;
    }

    @Transactional(readOnly = true)
    public Merchant get(String id) {
        return merchants.find(id).orElseThrow(() -> new NotFoundException("Merchant", id));
    }

    @Transactional(readOnly = true)
    public List<Merchant> list() {
        return merchants.findAll();
    }
}
