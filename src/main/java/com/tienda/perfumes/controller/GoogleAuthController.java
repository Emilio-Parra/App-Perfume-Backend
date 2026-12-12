package com.tienda.perfumes.controller;

import com.tienda.perfumes.config.ApiRutas;
import com.tienda.perfumes.model.Usuario;
import com.tienda.perfumes.repository.AdministradorRepository;
import com.tienda.perfumes.service.UsuarioService;
import com.tienda.perfumes.service.GooglePeopleService;
import com.tienda.perfumes.repository.UsuarioRepository;
import com.tienda.perfumes.security.JwtService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Login y registro con Google Identity Services.
 * La identidad se verifica con las claves publicas de Google (RS256).
 * NO da permisos ADMIN, NO acepta correos enviados por el frontend sin verificar,
 * Crea clientes con los datos verificados de Google y conserva los JWT propios.
 */
@RestController
@RequestMapping(ApiRutas.V1 + "/auth")
@Tag(name = "Autenticación", description = "Renovación JWT e inicio con Google")
public class GoogleAuthController {

    private static final String GOOGLE_JWKS = "https://www.googleapis.com/oauth2/v3/certs";
    private static final Set<String> ROLES_VALIDOS = Set.of("cliente", "vendedor");

    private final UsuarioRepository usuarios;
    private final JwtService jwtService;
    private final UsuarioService usuarioService;
    private final AdministradorRepository administradores;
    private final String adminEmail;
    private final NimbusJwtDecoder googleDecoder;
    private final String googleClientId;
    private final GooglePeopleService people;
    private final String googleClientSecret;
    private final String googleOrigin;

    public GoogleAuthController(UsuarioRepository usuarios, JwtService jwtService,
            UsuarioService usuarioService, AdministradorRepository administradores,
            @Value("${ADMIN_EMAIL:admin@duoc.cl}") String adminEmail,
            @Value("${GOOGLE_CLIENT_ID:}") String googleClientId,
            GooglePeopleService people,
            @Value("${GOOGLE_CLIENT_SECRET:}") String googleClientSecret,
            @Value("${GOOGLE_ORIGIN:http://localhost:5173}") String googleOrigin) {
        this.people = people;
        this.googleClientSecret = googleClientSecret.trim();
        this.googleOrigin = googleOrigin.trim();
        this.usuarios = usuarios;
        this.jwtService = jwtService;
        this.usuarioService = usuarioService;
        this.administradores = administradores;
        this.adminEmail = adminEmail == null ? "" : adminEmail.trim();
        this.googleClientId = googleClientId == null ? "" : googleClientId.trim();
        this.googleDecoder = NimbusJwtDecoder.withJwkSetUri(GOOGLE_JWKS)
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build();
    }

    public record GoogleRequest(
            String credential, String code) {}

    @PostMapping("/google")
    @Transactional
    @Operation(summary = "Iniciar sesión o registrar automáticamente un cliente con Google")
    public ResponseEntity<?> iniciarConGoogle(@Valid @RequestBody GoogleRequest solicitud,
            @RequestHeader(value = "Origin", required = false) String origin,
            @RequestHeader(value = "X-Requested-With", required = false) String requestedWith) {
        if (googleClientId.isBlank()) {
            return error(HttpStatus.SERVICE_UNAVAILABLE,
                    "El inicio con Google todavía no está configurado en este servidor.");
        }

        String credential = solicitud.credential();
        String googleAccessToken = null;
        if (solicitud.code() != null && !solicitud.code().isBlank()) {
            if (!googleOrigin.equals(origin) || !"XMLHttpRequest".equals(requestedWith)) {
                return error(HttpStatus.FORBIDDEN, "Origen de autorización Google no permitido.");
            }
            if (googleClientSecret.isBlank()) {
                return error(HttpStatus.SERVICE_UNAVAILABLE, "La importación de Google no está configurada. Usa el acceso normal con Google.");
            }
            try {
                var tokens = people.intercambiar(solicitud.code(), googleClientId, googleClientSecret, googleOrigin);
                credential = tokens.idToken();
                googleAccessToken = tokens.accessToken();
            } catch (RuntimeException ex) {
                return error(HttpStatus.UNAUTHORIZED, "No se pudo autorizar la importación. Intenta de nuevo o usa el acceso normal con Google.");
            }
        }
        if (credential == null || credential.isBlank()) {
            return error(HttpStatus.BAD_REQUEST, "La credencial de Google es obligatoria.");
        }
        Jwt jwt;
        try {
            // Verifica firma y fechas de expiracion con las claves publicas de Google.
            jwt = googleDecoder.decode(credential);
        } catch (JwtException | IllegalArgumentException ex) {
            return error(HttpStatus.UNAUTHORIZED, "La credencial de Google no es válida.");
        }

        String issuer = jwt.getIssuer() == null ? "" : jwt.getIssuer().toString();
        String subject = jwt.getSubject();
        String email = jwt.getClaimAsString("email");
        String dominioAlojado = jwt.getClaimAsString("hd");
        Object verificado = jwt.getClaim("email_verified");
        boolean emailVerificado = Boolean.TRUE.equals(verificado)
                || "true".equalsIgnoreCase(String.valueOf(verificado));

        if (!("https://accounts.google.com".equals(issuer)
                || "accounts.google.com".equals(issuer))
                || jwt.getAudience() == null || !jwt.getAudience().contains(googleClientId)
                || jwt.getExpiresAt() == null
                || subject == null || subject.isBlank()
                || !emailVerificado || email == null || email.isBlank()) {
            return error(HttpStatus.UNAUTHORIZED, "La cuenta de Google no se pudo verificar.");
        }

        // Google es autoridad sobre @gmail.com y dominios de Google Workspace
        // presentes en el claim 'hd'. Para otros correos, no vincular por email.
        String correo = email.trim().toLowerCase(Locale.ROOT);
        int arroba = correo.lastIndexOf('@');
        if (arroba < 1) {
            return error(HttpStatus.UNAUTHORIZED, "El correo de Google no es válido.");
        }
        String dominio = correo.substring(arroba + 1);
        boolean correoControladoPorGoogle = "gmail.com".equals(dominio)
                || (dominioAlojado != null
                    && dominio.equals(dominioAlojado.toLowerCase(Locale.ROOT)));
        if (!correoControladoPorGoogle) {
            return error(HttpStatus.FORBIDDEN,
                    "Usa una cuenta Gmail o una cuenta institucional de Google Workspace.");
        }

        if (correo.length() > 100) {
            return error(HttpStatus.BAD_REQUEST, "El correo no puede superar 100 caracteres.");
        }
        if ("admin@duoc.cl".equals(correo) || adminEmail.equalsIgnoreCase(correo)
                || administradores.existsByCorreo(correo)) {
            return error(HttpStatus.FORBIDDEN, "El administrador debe iniciar sesión por el acceso habitual.");
        }

        // 'sub' es un identificador estable de Google; el email puede cambiar.
        Usuario usuario = usuarios.findByGoogleSub(subject).orElse(null);
        if (usuario == null) {
            // Vinculacion inicial solo con correo verificado por Google.
            usuario = usuarios.findByCorreo(correo).orElse(null);
            if (usuario == null) {
                String nombre = textoPerfil(jwt.getClaimAsString("given_name"), 50);
                if (nombre.isBlank()) {
                    nombre = textoPerfil(jwt.getClaimAsString("name"), 50);
                }
                usuario = usuarioService.registrarConGoogle(correo, subject, nombre,
                        textoPerfil(jwt.getClaimAsString("family_name"), 100));
            }
            if (usuario.getGoogleSub() != null && !usuario.getGoogleSub().equals(subject)) {
                return error(HttpStatus.FORBIDDEN, "Esta cuenta ya está vinculada a otro usuario de Google.");
            }
        }

        String rol = usuario.getRol() == null ? "" : usuario.getRol().toLowerCase(Locale.ROOT);
        if (!ROLES_VALIDOS.contains(rol)) {
            return error(HttpStatus.FORBIDDEN,
                    "Este tipo de cuenta debe iniciar sesión por el acceso habitual.");
        }

        if (usuario.getGoogleSub() == null) {
            usuario.setGoogleSub(subject);
            usuarios.save(usuario);
        }

        if (googleAccessToken != null && "cliente".equals(rol)) {
            people.completarDatos(usuario, googleAccessToken);
            usuarios.save(usuario);
        }

        // Mismo formato de respuesta que /usuarios/login: React, roles, JWT y refresh
        // siguen funcionando sin ningun cambio en carrito, compras o panel vendedor.
        String token = jwtService.generarToken(usuario.getId().toString(),
                rol.toUpperCase(Locale.ROOT), Map.of("correo", usuario.getCorreo()));
        String refreshToken = jwtService.generarRefreshToken(usuario.getId().toString(),
                rol.toUpperCase(Locale.ROOT));

        Map<String, Object> respuesta = new LinkedHashMap<>();
        respuesta.put("id", usuario.getId());
        respuesta.put("rut", usuario.getRut());
        respuesta.put("correo", usuario.getCorreo());
        respuesta.put("nombre", usuario.getNombre());
        respuesta.put("apellido", usuario.getApellido());
        respuesta.put("rol", rol);
        respuesta.put("fechaNac", usuario.getFechaNac());
        respuesta.put("region", usuario.getRegion());
        respuesta.put("comuna", usuario.getComuna());
        respuesta.put("direccion", usuario.getDireccion());
        respuesta.put("token", token);
        respuesta.put("refreshToken", refreshToken);
        respuesta.put("tipoToken", "Bearer");
        respuesta.put("expiraEnMinutos", jwtService.getExpiracionMinutos());
        return ResponseEntity.ok(respuesta);
    }

    private String textoPerfil(String texto, int maximo) {
        if (texto == null) return "";
        String limpio = texto.trim();
        return limpio.length() > maximo ? limpio.substring(0, maximo) : limpio;
    }

    private ResponseEntity<Map<String, String>> error(HttpStatus status, String mensaje) {
        return ResponseEntity.status(status).body(Map.of("error", mensaje));
    }
}
