package com.api.supermercado.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Value("${app.security.admin.username}") private String adminUser;
    @Value("${app.security.admin.password}") private String adminPass;
    @Value("${app.security.cajero.username}") private String cajeroUser;
    @Value("${app.security.cajero.password}") private String cajeroPass;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public UserDetailsService userDetailsService(PasswordEncoder enc) {
        var admin = User.builder()
                .username(adminUser).password(enc.encode(adminPass))
                .roles("ADMIN").build();

        var cajero = User.builder()
                .username(cajeroUser).password(enc.encode(cajeroPass))
                .roles("CAJERO").build();

        return new InMemoryUserDetailsManager(admin, cajero);
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth

                // Identidad del usuario autenticado
                .requestMatchers(HttpMethod.GET, "/api/v1/auth/me").hasAnyRole("ADMIN","CAJERO")

                // Cierre de jornada: solo ADMIN
                .requestMatchers("/api/v1/cierre/**").hasRole("ADMIN")

                // Vencimientos: solo ADMIN
                .requestMatchers("/api/v1/lotes/proximos-vencer").hasRole("ADMIN")

                // Gestión de catálogo: solo ADMIN
                .requestMatchers(HttpMethod.POST,   "/api/v1/categorias/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.POST,   "/api/v1/productos/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.PUT,    "/api/v1/productos/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.DELETE, "/api/v1/productos/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.POST,   "/api/v1/lotes/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.PUT,    "/api/v1/lotes/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.PATCH,  "/api/v1/lotes/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.DELETE, "/api/v1/lotes/**").hasRole("ADMIN")

                // Consultas de catálogo e inventario: ADMIN y CAJERO
                .requestMatchers(HttpMethod.GET, "/api/v1/categorias/**").hasAnyRole("ADMIN","CAJERO")
                .requestMatchers(HttpMethod.GET, "/api/v1/productos/**").hasAnyRole("ADMIN","CAJERO")
                .requestMatchers(HttpMethod.GET, "/api/v1/lotes/**").hasAnyRole("ADMIN","CAJERO")

                // Ventas: ADMIN y CAJERO
                .requestMatchers("/api/v1/ventas/**").hasAnyRole("ADMIN","CAJERO")

                .anyRequest().authenticated()
            )
            .httpBasic(b -> {});

        return http.build();
    }
}
