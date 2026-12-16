package com.reconengine.payment.adapter.persistence;

import com.reconengine.payment.application.port.MerchantStore;
import com.reconengine.payment.domain.Merchant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcMerchantStore implements MerchantStore {

    private final JdbcClient jdbc;

    JdbcMerchantStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Merchant m) {
        jdbc.sql("INSERT INTO merchants (id, name, vpa, mdr_bps) VALUES (?, ?, ?, ?)")
                .params(m.id(), m.name(), m.vpa(), m.mdrBps())
                .update();
    }

    @Override
    public Optional<Merchant> find(String id) {
        return jdbc.sql("SELECT id, name, vpa, mdr_bps FROM merchants WHERE id = ?")
                .param(id)
                .query((rs, n) -> new Merchant(
                        rs.getString("id"), rs.getString("name"), rs.getString("vpa"), rs.getInt("mdr_bps")))
                .optional();
    }

    @Override
    public List<Merchant> findAll() {
        return jdbc.sql("SELECT id, name, vpa, mdr_bps FROM merchants ORDER BY id")
                .query((rs, n) -> new Merchant(
                        rs.getString("id"), rs.getString("name"), rs.getString("vpa"), rs.getInt("mdr_bps")))
                .list();
    }
}
