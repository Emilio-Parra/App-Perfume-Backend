package com.tienda.perfumes.dto;

import com.tienda.perfumes.validation.RutValido;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Datos que Google no proporciona o que el cliente debe confirmar. */
public record RegistroGoogleRequest(
        @NotBlank(message = "El RUN es obligatorio.") @RutValido String rut,
        @NotBlank(message = "El nombre es obligatorio.") @Size(max = 50) String nombre,
        @NotBlank(message = "El apellido es obligatorio.") @Size(max = 100) String apellido,
        @Size(max = 10) String fechaNac,
        @NotBlank(message = "La región es obligatoria.") @Size(max = 100) String region,
        @NotBlank(message = "La comuna es obligatoria.") @Size(max = 100) String comuna,
        @NotBlank(message = "La dirección es obligatoria.") @Size(max = 300) String direccion
) {}
