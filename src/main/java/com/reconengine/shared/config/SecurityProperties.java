package com.reconengine.shared.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Users for the built-in HTTP Basic realm. Production would delegate to an identity provider (OIDC). */
@ConfigurationProperties("recon.security")
public record SecurityProperties(List<User> users) {

    public record User(String username, String password, List<String> roles) {}
}
