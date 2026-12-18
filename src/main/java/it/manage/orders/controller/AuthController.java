package it.manage.orders.controller;

import it.auth.security.starter.service.AuthService;
import it.auth.security.core.dto.LoginRequestDTO;
import it.manage.orders.dto.RegisterUserDTO;
import it.manage.orders.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.Contract;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;
    private final UserService userService;


    @Contract(value = "null -> fail; !null -> !null")
    @GetMapping(value = "/login", consumes = "application/json", produces = "application/json")
    public ResponseEntity<Map<String, String>> login(@RequestBody @Valid LoginRequestDTO credentials) {
        return ResponseEntity.ok(authService.generateToken(credentials));
    }

    @Contract(value = "null -> fail; !null -> !null")
    @PostMapping(value = "/register-user", consumes = "application/json", produces = "application/text")
    public ResponseEntity<String> register(@RequestBody @Valid RegisterUserDTO userData) {
        try {
            return ResponseEntity.ok(userService.registerUser(userData));
        } catch (DataIntegrityViolationException e) {
            // due registrazioni concorrenti dello stesso username: la seconda insert viola la chiave
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already in use", e);
        }
    }
}
