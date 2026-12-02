package com.halilsahin.stockautomation.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;

import java.util.Locale;
import java.util.ResourceBundle;

@Configuration
@EnableWebSecurity
public class SecurityConfig {
    ResourceBundle bundle = ResourceBundle.getBundle("messages", new Locale("en"));
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        String loginPath = bundle.getString("login.path");
        String salesPath = bundle.getString("sales.path");
        http
                .authorizeHttpRequests(auth -> auth
                        // Login/navbar logoları herkese açık; /images altındaki eski müşteri belgeleri (fatura/çek)
                        // statik olarak sunulmaz, sadece /debts/document/{id} (giriş gerekli) üzerinden okunur.
                        .requestMatchers("/images/splash.png", "/images/splash.svg").permitAll()
                        .requestMatchers("/images/**").denyAll()
                        .requestMatchers( "/", "/css/**", "/js/**", "/error", "/products/get-product-by-barcode").permitAll()
                        .requestMatchers(loginPath).permitAll()
                        .requestMatchers(salesPath).authenticated()
                        .anyRequest().authenticated()
                )
                .formLogin(form -> form
                        .loginPage("/login")
                        .defaultSuccessUrl("/", true)
                        .failureUrl("/login?error=true")
                        .permitAll()
                )
                .logout(logout -> logout
                        .logoutUrl(bundle.getString("logout.path"))
                        .logoutSuccessUrl(loginPath)
                        .invalidateHttpSession(true)
                        .deleteCookies("JSESSIONID")
                        .permitAll()
                )
                .sessionManagement(session -> session
                        .invalidSessionUrl(loginPath));
        return http.build();
    }
}
