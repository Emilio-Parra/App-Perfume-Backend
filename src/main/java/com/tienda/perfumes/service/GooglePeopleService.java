package com.tienda.perfumes.service;

import com.tienda.perfumes.model.Usuario;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.text.Normalizer;
import java.nio.charset.StandardCharsets;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.*;

@Service
public class GooglePeopleService {
    private final RestClient http;
    private final Map<String, List<String[]>> comunas = new HashMap<>();

    public GooglePeopleService() {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4)).build());
        factory.setReadTimeout(Duration.ofSeconds(5));
        http = RestClient.builder().requestFactory(factory).build();
        // Mismo catálogo que utiliza el checkout. Sin adivinar comunas ni regiones.
        try (var in = getClass().getResourceAsStream("/google-comunas.tsv")) {
            if (in != null) {
                try (var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    reader.lines().forEach(line -> {
                        String[] pair = line.split("\t", -1);
                        if (pair.length == 2) comunas.computeIfAbsent(normalizar(pair[1]), k -> new ArrayList<>()).add(pair);
                    });
                }
            }
        } catch (java.io.IOException ignored) { /* sin catálogo no se infiere ubicación */ }
    }

    public record Tokens(String idToken, String accessToken) {}

    public Tokens intercambiar(String code, String clientId, String secret, String origin) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("code", code);
        form.add("client_id", clientId);
        form.add("client_secret", secret);
        form.add("redirect_uri", origin);
        form.add("grant_type", "authorization_code");
        Map<?, ?> result = http.post().uri("https://oauth2.googleapis.com/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                .retrieve().body(Map.class);
        if (result == null || !(result.get("id_token") instanceof String id) || id.isBlank()) {
            throw new IllegalArgumentException("Google no devolvió un ID token");
        }
        return new Tokens(id, texto(result.get("access_token")));
    }

    // El access token procede del mismo intercambio que el ID token validado.
    // No se guardan tokens de Google ni se consulta información sin autorización.
    // Cada permiso es independiente: un fallo no impide iniciar sesión.
    public void completarDatos(Usuario usuario, String accessToken) {
        if (accessToken == null || accessToken.isBlank()) return;
        if (vacio(usuario.getFechaNac())) {
            try { importarNacimiento(usuario, consultar(accessToken, "birthdays")); }
            catch (RuntimeException ignored) { /* opcional: permiso denegado o API indisponible */ }
        }
        if (vacio(usuario.getDireccion()) && vacio(usuario.getRegion()) && vacio(usuario.getComuna())) {
            try { importarDireccion(usuario, consultar(accessToken, "addresses")); }
            catch (RuntimeException ignored) { /* opcional */ }
        }
    }

    private Map<?, ?> consultar(String token, String campo) {
        return http.get().uri("https://people.googleapis.com/v1/people/me?personFields=" + campo + "&sources=READ_SOURCE_TYPE_PROFILE")
                .headers(h -> h.setBearerAuth(token)).retrieve().body(Map.class);
    }

    void importarNacimiento(Usuario usuario, Map<?, ?> perfil) {
        if (!vacio(usuario.getFechaNac())) return;
        for (Map<?, ?> item : elementos(perfil, "birthdays")) {
            if (!(item.get("date") instanceof Map<?, ?> fecha)) continue;
            try {
                int y = numero(fecha.get("year"));
                if (y < 1900) continue; // Google puede entregar solo día/mes
                LocalDate date = LocalDate.of(y, numero(fecha.get("month")), numero(fecha.get("day")));
                if (!date.isAfter(LocalDate.now())) { usuario.setFechaNac(date.toString()); return; }
            } catch (RuntimeException ignored) { /* fecha incompleta o inválida */ }
        }
    }

    void importarDireccion(Usuario usuario, Map<?, ?> perfil) {
        if (!vacio(usuario.getDireccion()) || !vacio(usuario.getRegion()) || !vacio(usuario.getComuna())) return;
        for (Map<?, ?> address : elementos(perfil, "addresses")) {
            String tipo = texto(address.get("type"));
            if ("work".equalsIgnoreCase(tipo)) continue; // no asumir que la oficina es domicilio
            String pais = texto(address.get("countryCode"));
            String nombrePais = normalizar(texto(address.get("country")));
            if ((!pais.isBlank() && !"CL".equalsIgnoreCase(pais)) ||
                    (pais.isBlank() && !nombrePais.isBlank() && !"chile".equals(nombrePais))) continue;
            String calle = texto(address.get("streetAddress"));
            String ciudad = texto(address.get("city"));
            if (calle.isBlank() || calle.length() > 255) continue;
            var matches = comunas.getOrDefault(normalizar(ciudad), List.of());
            String regionGoogle = normalizar(texto(address.get("region")));
            var filtradas = matches.stream().filter(pair -> regionGoogle.isBlank() ||
                    normalizar(pair[0]).equals(regionGoogle) ||
                    (regionGoogle.matches("(region )?metropolitana( de santiago)?") && normalizar(pair[0]).equals("region metropolitana de santiago"))) .toList();
            // La calle se importa si el país es Chile o la comuna coincide sin ambigüedad.
            boolean chile = "CL".equalsIgnoreCase(pais) || "chile".equals(nombrePais);
            if (!chile && filtradas.size() != 1) continue;
            usuario.setDireccion(calle);
            if (filtradas.size() == 1) {
                usuario.setRegion(filtradas.get(0)[0]);
                usuario.setComuna(filtradas.get(0)[1]);
            }
            return;
        }
    }

    private static List<Map<?, ?>> elementos(Map<?, ?> perfil, String clave) {
        List<Map<?, ?>> items = new ArrayList<>();
        if (perfil != null && perfil.get(clave) instanceof List<?> list) {
            for (Object item : list) if (item instanceof Map<?, ?> map) items.add(map);
        }
        // Preferir los valores que el usuario marcó como principales.
        items.sort(Comparator.comparing((Map<?, ?> m) -> !(m.get("metadata") instanceof Map<?, ?> meta && Boolean.TRUE.equals(meta.get("primary")))));
        return items;
    }
    private static String texto(Object value) { return value instanceof String s ? s.trim() : ""; }
    private static boolean vacio(String value) { return value == null || value.isBlank(); }
    private static int numero(Object value) { return value instanceof Number n ? n.intValue() : 0; }
    private static String normalizar(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT).trim();
    }
}
