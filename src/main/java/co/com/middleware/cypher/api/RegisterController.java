package co.com.middleware.cypher.api;

import co.com.middleware.cypher.api.dto.RegisterDto;
import co.com.middleware.cypher.auth.JwtService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class RegisterController {
    private final JwtService jwtService;

    public RegisterController(JwtService jwtService) { this.jwtService = jwtService; }

    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody RegisterDto req) {
        if (req == null || req.userId() == null || req.userId().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "userId requerido"));
        }
        // En un sistema real guardarías/validarías el usuario. TODO
        String token = jwtService.issueForUser(req.userId(), 60L * 60L * 24L * 30L); // 30 días
        return ResponseEntity.ok(Map.of("token", token));
    }
}
