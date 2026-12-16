package com.reconengine.shared.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Roles: MERCHANT creates payments, SWITCH posts UPI callbacks, OPERATOR runs reconciliation and proposes
 * resolutions (maker), SUPERVISOR approves them (checker). Four-eyes is also enforced in the database.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(Customizer.withDefaults())
                .authorizeHttpRequests(auth -> auth.requestMatchers(
                                "/actuator/health/**",
                                "/actuator/prometheus",
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/payments")
                        .hasRole("MERCHANT")
                        .requestMatchers("/api/v1/switch/**")
                        .hasRole("SWITCH")
                        .requestMatchers(HttpMethod.POST, "/api/v1/breaks/*/resolutions/*/approve")
                        .hasRole("SUPERVISOR")
                        .requestMatchers(HttpMethod.POST, "/api/v1/breaks/*/resolutions/*/reject")
                        .hasRole("SUPERVISOR")
                        .requestMatchers(HttpMethod.POST, "/api/v1/refunds/*/retry")
                        .hasRole("SUPERVISOR")
                        .requestMatchers("/api/v1/merchants/**", "/api/v1/simulator/**")
                        .hasRole("ADMIN")
                        .requestMatchers("/api/v1/**")
                        .hasRole("OPERATOR")
                        .anyRequest()
                        .authenticated());
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetailsService(SecurityProperties properties) {
        var manager = new InMemoryUserDetailsManager();
        properties
                .users()
                .forEach(user -> manager.createUser(User.withUsername(user.username())
                        .password(user.password())
                        .roles(user.roles().toArray(String[]::new))
                        .build()));
        return manager;
    }
}
