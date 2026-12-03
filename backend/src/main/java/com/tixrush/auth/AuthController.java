package com.tixrush.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public endpoints (no token needed, see SecurityConfig):
 *
 *   POST /api/auth/register          {email, password} -> 202 {status: VERIFY_EMAIL, ...}: a code is on its way
 *                                                         (201 + token if EMAIL_VERIFICATION=false)
 *   POST /api/auth/register/verify   {email, code}     -> 201 + token: the account exists now
 *   POST /api/auth/register/resend   {email}           -> 202, or 429 within a minute of the last code
 *   POST /api/auth/login             {email, password} -> 200 + token, or 401
 *   POST /api/auth/password/forgot   {email}           -> 202, always (says nothing about the email)
 *   POST /api/auth/password/reset    {token, password} -> 200 + token, or 400 if the link is bad/used/expired
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    public record VerifyRequest(@NotBlank @Email @Size(max = 254) String email,
                                @NotBlank @Pattern(regexp = "\\s*\\d{6}\\s*", message = "must be the 6-digit code") String code) {
    }

    public record EmailOnly(@NotBlank @Email @Size(max = 254) String email) {
    }

    public record ResetRequest(@NotBlank @Size(max = 100) String token,
                               // max 72: BCrypt only uses the first 72 bytes of a password.
                               @NotBlank @Size(min = 8, max = 72) String password) {
    }

    private final AuthService authService;
    private final SignupService signupService;
    private final PasswordResetService resetService;

    public AuthController(AuthService authService, SignupService signupService, PasswordResetService resetService) {
        this.authService = authService;
        this.signupService = signupService;
        this.resetService = resetService;
    }

    @PostMapping("/register")
    public ResponseEntity<Object> register(@Valid @RequestBody RegisterRequest request) {
        Object result = authService.register(request);
        return ResponseEntity.status(result instanceof AuthResponse ? HttpStatus.CREATED : HttpStatus.ACCEPTED).body(result);
    }

    @PostMapping("/register/verify")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse verify(@Valid @RequestBody VerifyRequest request) {
        return signupService.verify(AuthService.normalize(request.email()), request.code().trim());
    }

    @PostMapping("/register/resend")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SignupService.VerifyEmail resend(@Valid @RequestBody EmailOnly request) {
        return signupService.resend(AuthService.normalize(request.email()));
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    @PostMapping("/password/forgot")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void forgot(@Valid @RequestBody EmailOnly request) {
        resetService.forgot(AuthService.normalize(request.email()));
    }

    @PostMapping("/password/reset")
    public AuthResponse reset(@Valid @RequestBody ResetRequest request) {
        return resetService.reset(request.token(), request.password());
    }
}
