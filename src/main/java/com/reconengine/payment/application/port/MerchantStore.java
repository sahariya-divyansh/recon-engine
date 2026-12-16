package com.reconengine.payment.application.port;

import com.reconengine.payment.domain.Merchant;
import java.util.List;
import java.util.Optional;

public interface MerchantStore {

    void insert(Merchant merchant);

    Optional<Merchant> find(String id);

    List<Merchant> findAll();
}
