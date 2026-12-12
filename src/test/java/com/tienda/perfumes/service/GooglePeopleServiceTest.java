package com.tienda.perfumes.service;

import com.tienda.perfumes.model.Usuario;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class GooglePeopleServiceTest {
    private final GooglePeopleService service = new GooglePeopleService();

    @Test void importaFechaCompletaSinInventarAnio() {
        Usuario usuario = new Usuario();
        service.importarNacimiento(usuario, Map.of("birthdays", List.of(Map.of("date", Map.of("month", 5, "day", 3)))));
        assertNull(usuario.getFechaNac());
        service.importarNacimiento(usuario, Map.of("birthdays", List.of(Map.of("date", Map.of("year", 2000, "month", 5, "day", 3)))));
        assertEquals("2000-05-03", usuario.getFechaNac());
        service.importarNacimiento(usuario, Map.of("birthdays", List.of(Map.of("date", Map.of("year", 2001, "month", 5, "day", 3)))));
        assertEquals("2000-05-03", usuario.getFechaNac());
    }

    @Test void importaDireccionYNormalizaComuna() {
        Usuario usuario = new Usuario();
        service.importarDireccion(usuario, Map.of("addresses", List.of(Map.of(
                "countryCode", "CL", "streetAddress", "Calle Ejemplo 123",
                "city", "San Joaquin", "region", "Metropolitana"))));
        assertEquals("Calle Ejemplo 123", usuario.getDireccion());
        assertEquals("San Joaquín", usuario.getComuna());
        assertEquals("Región Metropolitana de Santiago", usuario.getRegion());
        assertNull(usuario.getRut());
    }

    @Test void noImportaDireccionExtranjeraNiReemplazaDatosExistentes() {
        Usuario usuario = new Usuario();
        service.importarDireccion(usuario, Map.of("addresses", List.of(Map.of("countryCode", "US", "streetAddress", "Example", "city", "Santiago"))));
        assertNull(usuario.getDireccion());
        usuario.setDireccion("Dirección existente");
        service.importarDireccion(usuario, Map.of("addresses", List.of(Map.of("countryCode", "CL", "streetAddress", "Otra dirección"))));
        assertEquals("Dirección existente", usuario.getDireccion());
    }
}
