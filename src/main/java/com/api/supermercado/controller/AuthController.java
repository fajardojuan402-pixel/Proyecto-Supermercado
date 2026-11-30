package com.api.supermercado.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exposes authenticated principal identity and authoritative role to the frontend
 * so the UI never infers roles from usernames client-side.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public record AuthMeResponse(String username, String role) {}

    @GetMapping("/me")
    public ResponseEntity<AuthMeResponse> me(Authentication authentication) {
        String role = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(a -> a.startsWith("ROLE_"))
                .map(a -> a.substring("ROLE_".length()))
                .findFirst()
                .orElse("CAJERO");
        return ResponseEntity.ok(new AuthMeResponse(authentication.getName(), role));
    }
}
