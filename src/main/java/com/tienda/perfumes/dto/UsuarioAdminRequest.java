package com.tienda.perfumes.dto;

import com.tienda.perfumes.validation.RutValido;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

/**
 * Datos que envía el panel de administración al crear o editar un cliente.
 * Mismas reglas que UsuarioForm.jsx.
 * La contraseña es obligatoria al crear y opcional al editar
 * (vacía = se mantiene la actual); eso lo controla UsuarioService.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record UsuarioAdminRequest(

        @RutValido
        String rut,

        @NotBlank(message = "El correo es obligatorio.")
        @Size(max = 100, message = "El correo no puede superar 100 caracteres.")
        @Email(message = "Ingresa un correo válido.")
        String correo,

        @Size(max = 50, message = "El nombre no puede superar 50 caracteres.")
        String nombre,

        @Size(max = 100, message = "El apellido no puede superar 100 caracteres.")
        String apellido,

        @Size(max = 10, message = "La contraseña debe tener entre 4 y 10 caracteres.")
        String pass,

        String rol,

        String fechaNac,

        @Size(max = 100, message = "La región no puede superar 100 caracteres.")
        String region,

        @Size(max = 100, message = "La comuna no puede superar 100 caracteres.")
        String comuna,

        @Size(max = 300, message = "La dirección no puede superar 300 caracteres.")
        String direccion
) {
}
